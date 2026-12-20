package com.yeager.spotter.wear

import org.json.JSONArray
import org.json.JSONObject

// What the phone sends (the snapshot) and what the watch keeps while a session runs.
// Formats: docs/wear-os.md. Weights are always kg; `units` only changes what's shown.

enum class Tracking { WEIGHT, REPS, TIME, CARDIO;
  companion object {
    fun of(s: String?) = when (s) {
      "reps" -> REPS
      "time" -> TIME
      "cardio" -> CARDIO
      else -> WEIGHT
    }
  }
}

// One set's numbers. Fields an exercise doesn't track are 0.
data class Lift(val kg: Double = 0.0, val reps: Int = 0, val sec: Int = 0, val m: Double = 0.0) {
  fun toJson(): JSONObject = JSONObject().put("kg", kg).put("reps", reps).put("sec", sec).put("m", m)

  companion object {
    fun of(o: JSONObject?): Lift? = o?.let {
      Lift(it.optDouble("kg", 0.0), it.optInt("reps", 0), it.optInt("sec", 0), it.optDouble("m", 0.0))
    }
  }
}

data class Exercise(
  val id: String,
  val name: String,
  val muscle: String,
  val equipment: String,
  val tracking: Tracking,
  val note: String?,
)

data class Item(
  val id: String,
  val ex: String,
  val sets: Int,
  val repsMin: Int,
  val repsMax: Int,
  val secMin: Int,
  val secMax: Int,
  val rest: Int,
)

data class Day(val id: String, val weekday: Int?, val name: String, val items: List<Item>)

data class LoggedSet(val id: String, val ex: String, val i: Int, val lift: Lift, val doneAt: Long)

data class OpenSession(
  val id: String,
  val dayId: String,
  val startedAt: Long,
  val ownerDevice: String,
  val ownerSince: Long,
  val sets: List<LoggedSet>,
  val counts: Map<String, Int>,
  val swaps: Map<String, String>,
  val order: List<String>,
  val ui: OpenUi? = null,
) {
  companion object {
    fun of(s: JSONObject?): OpenSession? {
      if (s == null) return null
      val owner = s.optJSONObject("owner")
      return OpenSession(
        id = s.getString("id"),
        dayId = s.getString("dayId"),
        startedAt = s.optLong("startedAt"),
        ownerDevice = owner?.optString("device") ?: "phone",
        ownerSince = owner?.optLong("since") ?: s.optLong("startedAt"),
        sets = s.optJSONArray("sets").objects().map { x ->
          LoggedSet(
            id = x.getString("id"),
            ex = x.getString("ex"),
            i = x.optInt("i"),
            lift = Lift(x.optDouble("kg", 0.0), x.optInt("reps"), x.optInt("sec"), x.optDouble("m", 0.0)),
            doneAt = x.optLong("doneAt"),
          )
        },
        counts = s.optJSONObject("counts").ints(),
        swaps = s.optJSONObject("swaps").strings(),
        order = s.optJSONArray("order").strings(),
        ui = OpenUi.of(s.optJSONObject("ui")),
      )
    }
  }
}

// Where the phone's workout is: the exercise on screen, a rest that's running, numbers
// typed but not ticked. Exercises by item id.
data class OpenUi(
  val item: String?,
  val restEndsAt: Long?,
  val restTotal: Long,
  val restNote: String,
  val into: String?,
  val lifts: Map<String, List<Lift?>>,
) {
  companion object {
    fun of(o: JSONObject?): OpenUi? = o?.let {
      val lifts = it.optJSONObject("lifts") ?: JSONObject()
      OpenUi(
        item = it.optStringOrNull("item"),
        restEndsAt = if (it.isNull("restEndsAt")) null else it.optLong("restEndsAt"),
        restTotal = it.optLong("restTotal"),
        restNote = it.optString("restNote"),
        into = it.optStringOrNull("into"),
        lifts = buildMap {
          for (k in lifts.keys()) {
            val row = lifts.optJSONArray(k) ?: continue
            put(k, (0 until row.length()).map { i -> Lift.of(row.optJSONObject(i)) })
          }
        },
      )
    }
  }
}

// What the phone sends as its open session changes: the session (null once it ends), and
// the last takeover, which outlives it.
data class PhoneLive(
  val at: Long,
  val open: OpenSession?,
  val ownerSession: String?,
  val ownerDevice: String?,
  val ownerSince: Long,
) {
  companion object {
    fun parse(text: String): PhoneLive {
      val o = JSONObject(text)
      val owner = o.optJSONObject("owner")
      return PhoneLive(
        at = o.optLong("at"),
        open = OpenSession.of(o.optJSONObject("open")),
        ownerSession = owner?.optStringOrNull("session"),
        ownerDevice = owner?.optStringOrNull("device"),
        ownerSince = owner?.optLong("since") ?: 0,
      )
    }
  }
}

data class Snapshot(
  val at: Long,
  val units: String,
  val restSets: Int?,
  val restExercises: Int?,
  val week: List<Int>,
  val days: List<Day>,
  val exercises: Map<String, Exercise>,
  val last: Map<String, List<Lift>>,
  val best: Map<String, Lift>,
  val bars: Map<String, Double>,
  val doneThisWeek: Set<String>,
  val doneToday: Set<String>,
  val open: OpenSession?,
) {
  val lb get() = units == "lb"

  companion object {
    fun parse(text: String): Snapshot {
      val o = JSONObject(text)
      val exercises = buildMap {
        val ex = o.optJSONObject("exercises") ?: JSONObject()
        for (id in ex.keys()) {
          val e = ex.getJSONObject(id)
          put(
            id,
            Exercise(
              id = id,
              name = e.optString("name", "Exercise"),
              muscle = e.optString("muscle"),
              equipment = e.optString("equipment"),
              tracking = Tracking.of(e.optString("tracking")),
              note = e.optStringOrNull("note"),
            ),
          )
        }
      }
      val days = o.optJSONArray("days").objects().map { d ->
        Day(
          id = d.getString("id"),
          weekday = if (d.isNull("weekday")) null else d.optInt("weekday"),
          name = d.optString("name", "Day"),
          items = d.optJSONArray("items").objects().map { i ->
            Item(
              id = i.getString("id"),
              ex = i.getString("ex"),
              sets = i.optInt("sets", 3),
              repsMin = i.optInt("repsMin", 8),
              repsMax = i.optInt("repsMax", 12),
              secMin = i.optInt("secMin", 30),
              secMax = i.optInt("secMax", 60),
              rest = i.optInt("rest", 90),
            )
          },
        )
      }
      val last = buildMap {
        val l = o.optJSONObject("last") ?: JSONObject()
        for (id in l.keys()) put(id, l.optJSONArray(id).objects().mapNotNull { Lift.of(it) })
      }
      val best = buildMap {
        val b = o.optJSONObject("best") ?: JSONObject()
        for (id in b.keys()) Lift.of(b.optJSONObject(id))?.let { put(id, it) }
      }
      val bars = buildMap {
        val b = o.optJSONObject("bars") ?: JSONObject()
        for (id in b.keys()) put(id, b.optDouble(id))
      }
      val rest = o.optJSONObject("rest")
      val open = OpenSession.of(o.optJSONObject("open"))
      return Snapshot(
        at = o.optLong("at"),
        units = o.optString("units", "kg"),
        restSets = rest?.optIntOrNull("sets"),
        restExercises = rest?.optIntOrNull("exercises"),
        week = o.optJSONArray("week")?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: listOf(6, 7, 1, 2, 3, 4, 5),
        days = days,
        exercises = exercises,
        last = last,
        best = best,
        bars = bars,
        doneThisWeek = o.optJSONArray("doneThisWeek").strings().toSet(),
        doneToday = o.optJSONArray("doneToday").strings().toSet(),
        open = open,
      )
    }
  }
}

// One set row on the watch: the numbers (pre-filled, then adjusted), and once ticked,
// the id it was logged under.
data class Row(val lift: Lift, val logId: String? = null, val doneAt: Long = 0) {
  val done get() = logId != null

  fun toJson(): JSONObject = lift.toJson().put("logId", logId ?: JSONObject.NULL).put("doneAt", doneAt)

  companion object {
    fun of(o: JSONObject) = Row(Lift.of(o)!!, o.optStringOrNull("logId"), o.optLong("doneAt"))
  }
}

// One exercise in the session. Its scheme and history are copied in when the session
// starts, so a plan edited on the phone mid-session can't pull the rug out.
data class Block(
  val itemId: String,
  val plannedEx: String,
  val ex: Exercise,
  val sets: Int,
  val repsMin: Int,
  val repsMax: Int,
  val secMin: Int,
  val secMax: Int,
  val rest: Int,
  val rows: List<Row>,
  val best: Lift?, // best from earlier sessions, for "new best."
  val last: List<Lift>, // last time's sets, for pre-fill
) {
  val done get() = rows.all { it.done }
  val active get() = rows.indexOfFirst { !it.done }

  fun toJson(): JSONObject = JSONObject()
    .put("itemId", itemId)
    .put("plannedEx", plannedEx)
    .put("ex", JSONObject()
      .put("id", ex.id).put("name", ex.name).put("muscle", ex.muscle).put("equipment", ex.equipment)
      .put("tracking", ex.tracking.name).put("note", ex.note ?: JSONObject.NULL))
    .put("sets", sets).put("repsMin", repsMin).put("repsMax", repsMax)
    .put("secMin", secMin).put("secMax", secMax).put("rest", rest)
    .put("rows", JSONArray(rows.map { it.toJson() }))
    .put("best", best?.toJson() ?: JSONObject.NULL)
    .put("last", JSONArray(last.map { it.toJson() }))

  companion object {
    fun of(o: JSONObject): Block {
      val e = o.getJSONObject("ex")
      return Block(
        itemId = o.getString("itemId"),
        plannedEx = o.getString("plannedEx"),
        ex = Exercise(
          e.getString("id"), e.optString("name"), e.optString("muscle"), e.optString("equipment"),
          Tracking.valueOf(e.optString("tracking", "WEIGHT")), e.optStringOrNull("note"),
        ),
        sets = o.optInt("sets"),
        repsMin = o.optInt("repsMin"),
        repsMax = o.optInt("repsMax"),
        secMin = o.optInt("secMin"),
        secMax = o.optInt("secMax"),
        rest = o.optInt("rest"),
        rows = o.optJSONArray("rows").objects().map { Row.of(it) },
        best = Lift.of(o.optJSONObject("best")),
        last = o.optJSONArray("last").objects().mapNotNull { Lift.of(it) },
      )
    }
  }
}

// The session running on the watch.
data class Active(
  val id: String,
  val dayId: String,
  val dayName: String,
  val startedAt: Long,
  val ownerSince: Long, // when the watch took it (or started it)
  val blocks: List<Block>,
  val index: Int,
  val restEndsAt: Long? = null,
  val restTotal: Long = 0,
  val restNote: String = "",
  val restingInto: Int? = null, // the exercise rest hands over to, after an exercise's last set
  val bestUntil: Long = 0, // "new best." shows until then
  val removed: Set<String> = emptySet(), // sets unticked here, so the phone's copy stays gone
) {
  val allDone get() = blocks.all { it.done }
  val setsDone get() = blocks.sumOf { b -> b.rows.count { it.done } }

  fun toJson(): JSONObject = JSONObject()
    .put("id", id).put("dayId", dayId).put("dayName", dayName)
    .put("startedAt", startedAt).put("ownerSince", ownerSince)
    .put("blocks", JSONArray(blocks.map { it.toJson() }))
    .put("index", index)
    .put("restEndsAt", restEndsAt ?: JSONObject.NULL)
    .put("restTotal", restTotal)
    .put("restNote", restNote)
    .put("restingInto", restingInto ?: JSONObject.NULL)
    .put("bestUntil", bestUntil)
    .put("removed", JSONArray(removed.toList()))

  companion object {
    fun of(o: JSONObject) = Active(
      id = o.getString("id"),
      dayId = o.getString("dayId"),
      dayName = o.optString("dayName"),
      startedAt = o.getLong("startedAt"),
      ownerSince = o.optLong("ownerSince"),
      blocks = o.optJSONArray("blocks").objects().map { Block.of(it) },
      index = o.optInt("index"),
      restEndsAt = if (o.isNull("restEndsAt")) null else o.optLong("restEndsAt"),
      restTotal = o.optLong("restTotal"),
      restNote = o.optString("restNote"),
      restingInto = if (o.isNull("restingInto")) null else o.optInt("restingInto"),
      bestUntil = o.optLong("bestUntil"),
      removed = o.optJSONArray("removed").strings().toSet(),
    )
  }
}

// ---------- org.json helpers ----------

fun JSONArray?.objects(): List<JSONObject> =
  if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONArray?.strings(): List<String> =
  if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it, null) }

fun JSONObject?.ints(): Map<String, Int> =
  if (this == null) emptyMap() else buildMap { for (k in keys()) put(k, optInt(k)) }

fun JSONObject?.strings(): Map<String, String> =
  if (this == null) emptyMap() else buildMap { for (k in keys()) put(k, optString(k)) }

fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key) || !has(key)) null else optString(key)

fun JSONObject.optIntOrNull(key: String): Int? = if (isNull(key) || !has(key)) null else optInt(key)
