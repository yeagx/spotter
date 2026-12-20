package com.yeager.spotter.wear

import android.content.Context
import androidx.core.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

// Everything the watch knows, in one place: the phone's last snapshot, the session
// running here, and the outbox of what was done here that the phone hasn't got yet.
// All of it is kept on disk, so a watch restart mid-session loses nothing.
//
// Every change to the session goes through here, and each one the phone needs to hear
// about becomes an op (docs/wear-os.md) in the outbox, sent by Sync.

data class Finished(val dayName: String, val sets: Int, val exercises: Int, val minutes: Int, val avgBpm: Int?, val bests: Int)

object Store {
  private const val ENDED_MAX = 20

  private lateinit var app: Context
  private val lock = Any()

  private val _snapshot = MutableStateFlow<Snapshot?>(null)
  val snapshot: StateFlow<Snapshot?> = _snapshot.asStateFlow()

  private val _active = MutableStateFlow<Active?>(null)
  val active: StateFlow<Active?> = _active.asStateFlow()

  // Said once, on Today: "Continued on your phone."
  private val _notice = MutableStateFlow<String?>(null)
  val notice: StateFlow<String?> = _notice.asStateFlow()

  // The session just finished, for the "locked in." screen.
  private val _finished = MutableStateFlow<Finished?>(null)
  val finished: StateFlow<Finished?> = _finished.asStateFlow()

  // Days finished here, by id, with when: the phone's snapshot catches up once synced.
  private val localDone = mutableMapOf<String, Long>()
  private val outbox = mutableListOf<JSONObject>()
  private val heart = mutableListOf<Pair<Long, Int>>()
  private var heartFor: String? = null // the session those beats belong to
  private var phone: PhoneLive? = null // the phone's open session, as it last said
  private val ended = mutableListOf<String>() // finished here; the phone may not know yet

  private var ready = false

  fun init(context: Context): Unit = synchronized(lock) {
    if (ready) return
    app = context.applicationContext
    read("live.json")?.let { runCatching { phone = PhoneLive.parse(it) } }
    read("snapshot.json")?.let { runCatching { _snapshot.value = withLive(Snapshot.parse(it)) } }
    read("ended.json")?.let { runCatching { ended += JSONArray(it).strings() } }
    heartFor = read("heart-for.txt")
    read("active.json")?.let { runCatching { _active.value = Active.of(JSONObject(it)) } }
    read("outbox.json")?.let { runCatching { outbox += JSONArray(it).objects() } }
    read("done.json")?.let { runCatching { val o = JSONObject(it); for (k in o.keys()) localDone[k] = o.getLong(k) } }
    read("heart.json")?.let {
      runCatching {
        val a = JSONArray(it)
        for (i in 0 until a.length()) a.optJSONArray(i)?.let { p -> heart += p.getLong(0) to p.getInt(1) }
      }
    }
    ready = true
  }

  // ---------- From the phone ----------

  fun onSnapshot(text: String) {
    val snap = runCatching { Snapshot.parse(text) }.getOrNull() ?: return
    synchronized(lock) {
      val current = _snapshot.value
      if (current != null && current.at > snap.at) return // an older one, late
      write("snapshot.json", text)
      _snapshot.value = withLive(snap)
      follow(_snapshot.value?.open)
      // Days the phone now knows are done no longer need remembering here.
      localDone.keys.retainAll { it !in snap.doneThisWeek }
      saveDone()
    }
    changed()
  }

  // The phone's open session changed: a set, a rest, another exercise, or it ended.
  fun onLive(text: String) {
    val live = runCatching { PhoneLive.parse(text) }.getOrNull() ?: return
    synchronized(lock) {
      if ((phone?.at ?: 0L) >= live.at) return
      phone = live
      write("live.json", text)
      _snapshot.value = _snapshot.value?.let { withLive(it) }
      val a = _active.value
      if (a != null && live.ownerSession == a.id && live.ownerDevice == "phone" && live.ownerSince > a.ownerSince) {
        handedOff(finished = live.open?.id != a.id)
      } else {
        follow(live.open)
      }
    }
    changed()
  }

  // The snapshot with whichever word on the open session is newer.
  private fun withLive(snap: Snapshot): Snapshot {
    val live = phone ?: return snap
    return if (live.at > snap.at) snap.copy(open = live.open) else snap
  }

  // What the phone says about the session running here: it took it over, or it logged a
  // set this one hasn't got.
  private fun follow(open: OpenSession?) {
    val a = _active.value ?: return
    if (open == null || open.id != a.id) return
    if (open.ownerDevice == "phone" && open.ownerSince > a.ownerSince) {
      handedOff()
      return
    }
    val merged = Workout.mergeSets(a, open)
    if (merged != a) set(merged)
  }

  // The session open on the phone, to show and carry on from. Not one that ended here:
  // the phone may not have heard yet.
  fun openElsewhere(snap: Snapshot): OpenSession? = synchronized(lock) {
    snap.open?.takeIf { it.id != _active.value?.id && it.id !in ended }
  }

  // "Continue here" pressed on the phone.
  fun onOwner(text: String) {
    val o = runCatching { JSONObject(text) }.getOrNull() ?: return
    synchronized(lock) {
      val a = _active.value ?: return
      if (o.optString("session") == a.id && o.optString("device") == "phone" && o.optLong("since") > a.ownerSince) {
        handedOff()
      }
    }
    changed()
  }

  private fun handedOff(finished: Boolean = false) {
    // The heart rate so far goes with it. Kept here too: if the session comes back, it
    // carries on from these beats.
    _active.value?.let { queueHeart(it.id) }
    saveHeart()
    _active.value = null
    write("active.json", null)
    _notice.value = if (finished) "Finished on your phone." else "Continued on your phone."
  }

  fun clearNotice() {
    _notice.value = null
  }

  fun clearFinished() {
    _finished.value = null
  }

  // ---------- Today ----------

  fun doneThisWeek(snap: Snapshot): Set<String> {
    val weekStart = weekStart(snap)
    return snap.doneThisWeek + localDone.filterValues { it >= weekStart }.keys
  }

  fun doneToday(snap: Snapshot): Set<String> {
    val dayStart = dayStart(System.currentTimeMillis())
    return snap.doneToday + localDone.filterValues { it >= dayStart }.keys
  }

  private fun dayStart(now: Long): Long {
    val c = java.util.Calendar.getInstance().apply {
      timeInMillis = now
      set(java.util.Calendar.HOUR_OF_DAY, 0)
      set(java.util.Calendar.MINUTE, 0)
      set(java.util.Calendar.SECOND, 0)
      set(java.util.Calendar.MILLISECOND, 0)
    }
    return c.timeInMillis
  }

  private fun weekStart(snap: Snapshot): Long {
    val back = max(0, snap.week.indexOf(Workout.today()))
    val c = java.util.Calendar.getInstance().apply { timeInMillis = dayStart(System.currentTimeMillis()) }
    c.add(java.util.Calendar.DAY_OF_MONTH, -back)
    return c.timeInMillis
  }

  // ---------- Starting ----------

  fun start(day: Day) {
    val snap = _snapshot.value ?: return
    synchronized(lock) {
      if (_active.value != null) return
      val now = System.currentTimeMillis()
      val a = Workout.start(day, snap, UUID.randomUUID().toString(), now)
      queue(op("session").put("id", a.id).put("dayId", day.id).put("startedAt", now).put("device", "watch"))
      queue(op("owner").put("session", a.id).put("device", "watch").put("since", now))
      heartOf(a.id)
      set(a)
    }
    changed()
  }

  // The phone's open session, carried on here from the same moment, mid-rest included.
  fun continueOpen() {
    val snap = _snapshot.value ?: return
    val open = openElsewhere(snap) ?: return
    val day = snap.days.firstOrNull { it.id == open.dayId } ?: return
    // Always later than the phone's own takeover, even if the phone's clock runs ahead.
    val now = System.currentTimeMillis()
    val since = max(now, open.ownerSince + 1)
    synchronized(lock) {
      if (_active.value != null) return
      val a = Workout.resume(open, day, snap, since, now)
      val owner = op("owner").put("session", a.id).put("device", "watch").put("since", since)
      queue(owner)
      Sync.sendOwner(app, owner)
      heartOf(a.id)
      set(a)
    }
    changed()
  }

  // ---------- During a session ----------

  private fun restAfterSet(b: Block) = _snapshot.value?.restSets ?: b.rest
  private fun restAfterExercise(b: Block) = _snapshot.value?.restExercises ?: restAfterSet(b)

  fun goTo(bi: Int) = edit { a -> if (bi in a.blocks.indices) a.copy(index = bi, restingInto = null) else a }

  fun adjust(bi: Int, ri: Int, field: Workout.Field, dir: Int) {
    val lb = _snapshot.value?.lb ?: false
    edit { a ->
      val b = a.blocks.getOrNull(bi) ?: return@edit a
      val row = b.rows.getOrNull(ri) ?: return@edit a
      if (row.done) return@edit a
      a.withRow(bi, ri, row.copy(lift = Workout.step(row.lift, field, dir, lb)))
    }
  }

  enum class Logged { OK, MISSING, NEW_BEST, NONE }

  // Ticks the exercise's next set with the numbers on screen.
  fun log(bi: Int): Logged {
    var result = Logged.NONE
    edit { a ->
      val b = a.blocks.getOrNull(bi) ?: return@edit a
      val ri = b.active
      if (ri < 0) return@edit a
      val row = b.rows[ri]
      val t = b.ex.tracking
      if (!Workout.ready(row.lift, t)) {
        result = Logged.MISSING
        return@edit a
      }
      val now = System.currentTimeMillis()
      val id = UUID.randomUUID().toString()
      var rows = b.rows.toMutableList()
      rows[ri] = Row(row.lift, id, now)
      // First time on a lift there's nothing to pre-fill from: carry this weight down.
      if (t == Tracking.WEIGHT) {
        for (j in ri + 1 until rows.size) if (!rows[j].done && rows[j].lift.kg == 0.0) rows[j] = rows[j].copy(lift = rows[j].lift.copy(kg = row.lift.kg))
      }
      // New best: beats every earlier session and every set already done today.
      val today = Workout.top(b.rows.filterIndexed { j, r -> j != ri && r.done }.map { it.lift }, t)
      val isBest = b.best != null && Workout.beats(row.lift, b.best, t) && Workout.beats(row.lift, today, t)
      val nb = b.copy(rows = rows)
      val blocks = a.blocks.toMutableList().also { it[bi] = nb }

      queue(
        op("set").put("id", id).put("session", a.id).put("ex", b.ex.id).put("item", b.itemId).put("i", ri)
          .put("kg", row.lift.kg).put("reps", row.lift.reps).put("sec", row.lift.sec).put("m", row.lift.m)
          .put("doneAt", now).put("at", now),
      )

      val sessionDone = blocks.all { it.done }
      val nextInBlock = nb.active
      val exerciseDone = nextInBlock == -1
      val next = Workout.nextOpen(blocks, bi)
      val rest = if (exerciseDone) restAfterExercise(b) else restAfterSet(b)
      result = if (isBest) Logged.NEW_BEST else Logged.OK
      var out = a.copy(blocks = blocks, bestUntil = if (isBest) now + Workout.NEW_BEST_MS else a.bestUntil)
      if (!sessionDone && rest > 0) {
        out = out.copy(
          restEndsAt = now + rest * 1000L,
          restTotal = rest * 1000L,
          restNote = when {
            !exerciseDone -> "${b.ex.name} · set ${nextInBlock + 1}"
            next != null -> "Up next: ${blocks[next].ex.name}."
            else -> ""
          },
          restingInto = if (exerciseDone) next else null,
        )
      } else if (!sessionDone && exerciseDone && next != null) {
        out = out.copy(index = next)
      }
      out
    }
    return result
  }

  fun untick(bi: Int, ri: Int) = edit { a ->
    val row = a.blocks.getOrNull(bi)?.rows?.getOrNull(ri) ?: return@edit a
    val id = row.logId ?: return@edit a
    queue(op("unset").put("id", id).put("session", a.id).put("at", System.currentTimeMillis()))
    a.withRow(bi, ri, row.copy(logId = null, doneAt = 0)).copy(removed = a.removed + id)
  }

  fun addSet(bi: Int) = edit { a ->
    val b = a.blocks.getOrNull(bi) ?: return@edit a
    val nb = b.copy(rows = b.rows + Row(b.rows.last().lift))
    queue(op("count").put("session", a.id).put("item", b.itemId).put("sets", nb.rows.size).put("at", System.currentTimeMillis()))
    a.copy(blocks = a.blocks.toMutableList().also { it[bi] = nb })
  }

  // Fewer sets today: only the last set, and only while it's not ticked, so set numbers
  // never shift under the phone.
  fun removeSet(bi: Int): Boolean {
    var ok = false
    edit { a ->
      val b = a.blocks.getOrNull(bi) ?: return@edit a
      if (b.rows.size <= 1 || b.rows.last().done) return@edit a
      ok = true
      val nb = b.copy(rows = b.rows.dropLast(1))
      queue(op("count").put("session", a.id).put("item", b.itemId).put("sets", nb.rows.size).put("at", System.currentTimeMillis()))
      a.copy(blocks = a.blocks.toMutableList().also { it[bi] = nb })
    }
    return ok
  }

  // Something else for this exercise today. Not once a set is ticked: those sets belong
  // to the exercise they were done on.
  fun swap(bi: Int, exId: String) {
    val snap = _snapshot.value ?: return
    edit { a ->
      val b = a.blocks.getOrNull(bi) ?: return@edit a
      if (b.rows.any { it.done }) return@edit a
      val item = Item(b.itemId, exId, b.sets, b.repsMin, b.repsMax, b.secMin, b.secMax, b.rest)
      val nb = Workout.block(item, Workout.exerciseOf(exId, snap), b.plannedEx, snap, b.rows.size)
      queue(
        op("swap").put("session", a.id).put("item", b.itemId)
          .put("ex", if (exId == b.plannedEx) JSONObject.NULL else exId).put("at", System.currentTimeMillis()),
      )
      a.copy(blocks = a.blocks.toMutableList().also { it[bi] = nb })
    }
  }

  fun skipRest() = edit { a ->
    if (a.restEndsAt == null) return@edit a
    a.copy(restEndsAt = null, index = a.restingInto ?: a.index, restingInto = null)
  }

  fun addRest() = edit { a ->
    val ends = a.restEndsAt ?: return@edit a
    a.copy(restEndsAt = ends + Workout.EXTRA_REST_MS, restTotal = a.restTotal + Workout.EXTRA_REST_MS)
  }

  // Rest ran out (the screen's clock, or the alarm with the screen off).
  fun restEnded() = edit { a ->
    val ends = a.restEndsAt ?: return@edit a
    if (System.currentTimeMillis() < ends - 500) return@edit a
    a.copy(restEndsAt = null, index = a.restingInto ?: a.index, restingInto = null)
  }

  fun addHeart(at: Long, bpm: Int) {
    if (bpm <= 0 || bpm >= 250) return
    synchronized(lock) {
      heart += at to bpm
      // Saved every so often, not every beat.
      if (heart.size % 12 == 0) saveHeart()
    }
  }

  val heartNow: Int? get() = synchronized(lock) { heart.lastOrNull()?.takeIf { System.currentTimeMillis() - it.first < 30_000 }?.second }

  // Ends the session. With nothing ticked, it isn't kept (the phone does the same).
  fun finish() {
    synchronized(lock) {
      val a = _active.value ?: return
      val now = System.currentTimeMillis()
      val sets = a.setsDone
      val avg = if (sets > 0) queueHeart(a.id) else null
      ended += a.id
      while (ended.size > ENDED_MAX) ended.removeAt(0)
      write("ended.json", JSONArray(ended).toString())
      queue(op("finish").put("session", a.id).put("finishedAt", now))
      if (sets > 0) {
        localDone[a.dayId] = now
        saveDone()
        _finished.value = Finished(
          dayName = a.dayName,
          sets = sets,
          exercises = a.blocks.count { b -> b.rows.any { it.done } },
          minutes = max(1, ((now - a.startedAt) / 60_000).toInt()),
          avgBpm = avg,
          bests = Workout.bests(a),
        )
      }
      _active.value = null
      write("active.json", null)
      clearHeart()
    }
    changed()
  }

  // Where the workout is right now, for the phone (Sync.pushLive). Null without one.
  fun live(): JSONObject? = synchronized(lock) {
    val a = _active.value ?: return null
    val rest = a.restEndsAt?.takeIf { it > System.currentTimeMillis() }
    val lifts = JSONObject()
    for (b in a.blocks) {
      lifts.put(b.itemId, JSONArray().apply { for (r in b.rows) put(if (r.done) JSONObject.NULL else r.lift.toJson()) })
    }
    JSONObject()
      .put("type", "live")
      .put("session", a.id)
      .put("since", a.ownerSince)
      .put("item", a.blocks.getOrNull(a.index)?.itemId ?: JSONObject.NULL)
      .put("restEndsAt", rest ?: JSONObject.NULL)
      .put("restTotal", a.restTotal)
      .put("restNote", a.restNote)
      .put("into", a.restingInto?.let { a.blocks.getOrNull(it)?.itemId } ?: JSONObject.NULL)
      .put("lifts", lifts)
      .put("line", Workout.line(a))
      .put("done", a.setsDone)
      .put("total", a.blocks.sumOf { it.rows.size })
  }

  // ---------- Outbox ----------

  fun pending(): List<JSONObject> = synchronized(lock) { outbox.toList() }

  // Sync put these into the Data Layer, which keeps them until the phone has them.
  fun sent(ops: List<JSONObject>) = synchronized(lock) {
    val ids = ops.map { it.optString("op") }.toSet()
    outbox.removeAll { it.optString("op") in ids }
    write("outbox.json", JSONArray(outbox).toString())
  }

  private fun op(type: String) = JSONObject().put("op", "w-${UUID.randomUUID()}").put("type", type)

  private fun queue(o: JSONObject) {
    outbox += o
    write("outbox.json", JSONArray(outbox).toString())
  }

  // ---------- Plumbing ----------

  private fun edit(fn: (Active) -> Active) {
    synchronized(lock) {
      val a = _active.value ?: return
      val next = fn(a)
      if (next == a) return
      set(next)
    }
    changed()
  }

  private fun set(a: Active) {
    _active.value = a
    write("active.json", a.toJson().toString())
  }

  private fun Active.withRow(bi: Int, ri: Int, row: Row): Active {
    val b = blocks[bi]
    val rows = b.rows.toMutableList().also { it[ri] = row }
    return copy(blocks = blocks.toMutableList().also { it[bi] = b.copy(rows = rows) })
  }

  private fun clearHeart() {
    heart.clear()
    write("heart.json", null)
  }

  // Beats are kept per session: the same one coming back from the phone adds to its own.
  private fun heartOf(session: String) {
    if (heartFor == session) return
    clearHeart()
    heartFor = session
    write("heart-for.txt", session)
  }

  // The session's heart rate so far, to the phone (it replaces what the phone had).
  // Returns the average.
  private fun queueHeart(session: String): Int? {
    if (heart.isEmpty() || heartFor != session) return null
    val avg = heart.map { it.second }.average().roundToInt()
    // About one sample every 10 s is plenty for a chart and keeps the batch small.
    val samples = JSONArray()
    var lastAt = 0L
    for ((t, bpm) in heart) {
      if (t - lastAt < 10_000) continue
      lastAt = t
      samples.put(JSONArray().put(t).put(bpm))
    }
    queue(op("heart").put("session", session).put("avg", avg).put("max", heart.maxOf { it.second }).put("samples", samples))
    return avg
  }

  private fun saveHeart() = write("heart.json", JSONArray(heart.map { JSONArray().put(it.first).put(it.second) }).toString())

  private fun saveDone() = write("done.json", JSONObject(localDone.mapValues { it.value }).toString())

  // After any change: send what's new, keep the rest alarm, the Ongoing Activity and the
  // Tile in step.
  private fun changed() {
    if (!ready) return
    Sync.flush(app)
    Sync.pushLive(app)
    RestAlarm.sync(app, _active.value?.restEndsAt)
    WorkoutService.sync(app, _active.value != null)
    TodayTileService.refresh(app)
  }

  private fun read(name: String): String? = runCatching {
    val f = File(app.filesDir, name)
    if (!f.exists()) null else AtomicFile(f).readFully().toString(Charsets.UTF_8)
  }.getOrNull()

  private fun write(name: String, text: String?) {
    runCatching {
      val file = AtomicFile(File(app.filesDir, name))
      if (text == null) {
        file.delete()
        return
      }
      val out = file.startWrite()
      try {
        out.write(text.toByteArray(Charsets.UTF_8))
        file.finishWrite(out)
      } catch (e: Exception) {
        file.failWrite(out)
      }
    }
  }
}
