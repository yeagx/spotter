package com.yeager.spotter.wear

import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// The workout's rules, the same as the phone's (src/app/workout/[id].tsx,
// src/db/sessions.ts, src/lib/plates.ts, src/lib/catchUp.ts). Plain Kotlin, no Android.

object Workout {
  const val LB_PER_KG = 2.2046226218
  private const val M_PER_MI = 1609.344
  const val EXTRA_REST_MS = 15_000L
  const val NEW_BEST_MS = 4_000L

  // ---------- Units ----------

  fun kgToUnit(kg: Double, lb: Boolean) = if (lb) kg * LB_PER_KG else kg
  fun unitToKg(v: Double, lb: Boolean) = if (lb) v / LB_PER_KG else v
  fun mToUnit(m: Double, lb: Boolean) = m / if (lb) M_PER_MI else 1000.0
  fun unitToM(v: Double, lb: Boolean) = v * if (lb) M_PER_MI else 1000.0

  // "72.9", "20", "22.5": at most `decimals` decimals, no trailing ".0".
  fun number(n: Double, decimals: Int = 1): String {
    var f = 1.0
    repeat(decimals) { f *= 10 }
    val r = (n * f).roundToLong() / f
    return if (r == r.toLong().toDouble()) r.toLong().toString() else r.toString()
  }

  fun weight(kg: Double, lb: Boolean) = number(kgToUnit(kg, lb))
  fun distance(m: Double, lb: Boolean) = number(mToUnit(m, lb), 2)
  fun unit(lb: Boolean) = if (lb) "lb" else "kg"
  fun distUnit(lb: Boolean) = if (lb) "mi" else "km"

  // "45 s" under a minute, "1:30" from there.
  fun seconds(sec: Int) = if (sec < 60) "$sec s" else "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"

  // "1:05" for a countdown.
  fun clock(ms: Long): String {
    val s = max(0L, (ms + 999) / 1000)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
  }

  // One set in full: "60 kg × 8", "12 reps", "45 s", "20 min · 3.1 km".
  fun lift(l: Lift, t: Tracking, lb: Boolean): String = when (t) {
    Tracking.REPS -> "${l.reps} reps"
    Tracking.TIME -> seconds(l.sec)
    Tracking.CARDIO -> "${number(l.sec / 60.0)} min" + if (l.m > 0) " · ${distance(l.m, lb)} ${distUnit(lb)}" else ""
    Tracking.WEIGHT -> if (l.kg == 0.0) "${l.reps} reps" else "${weight(l.kg, lb)} ${unit(lb)} × ${l.reps}"
  }

  private fun range(a: Int, b: Int) = if (a == b) "$a" else "$a–$b"

  // "3 sets · 8–12 reps", "20 min".
  fun scheme(b: Block): String {
    val target = when (b.ex.tracking) {
      Tracking.TIME -> "${range(b.secMin, b.secMax)} s"
      Tracking.CARDIO -> if (b.secMin == b.secMax) "${number(b.secMin / 60.0)} min" else "${number(b.secMin / 60.0)}–${number(b.secMax / 60.0)} min"
      else -> "${range(b.repsMin, b.repsMax)} reps"
    }
    if (b.ex.tracking == Tracking.CARDIO && b.rows.size == 1) return target
    return "${b.rows.size} ${if (b.rows.size == 1) "set" else "sets"} · $target"
  }

  // ---------- Bests ----------

  // Whether set a beats b, by what the exercise tracks: heavier then more reps; most
  // reps; longest; farthest then longest.
  fun beats(a: Lift, b: Lift?, t: Tracking): Boolean {
    if (b == null) return true
    val order: List<Pair<Double, Double>> = when (t) {
      Tracking.REPS -> listOf(a.reps.toDouble() to b.reps.toDouble(), a.kg to b.kg)
      Tracking.TIME -> listOf(a.sec.toDouble() to b.sec.toDouble())
      Tracking.CARDIO -> listOf(a.m to b.m, a.sec.toDouble() to b.sec.toDouble())
      Tracking.WEIGHT -> listOf(a.kg to b.kg, a.reps.toDouble() to b.reps.toDouble())
    }
    for ((x, y) in order) if (abs(x - y) > 1e-9) return x > y
    return false
  }

  fun top(sets: List<Lift>, t: Tracking): Lift? = sets.fold(null as Lift?) { top, s -> if (beats(s, top, t)) s else top }

  // ---------- Rows ----------

  // Whether a row has what's needed to log it. An empty kg is bodyweight (0); an empty
  // distance just wasn't measured.
  fun ready(l: Lift, t: Tracking) = when (t) {
    Tracking.REPS, Tracking.WEIGHT -> l.reps > 0
    Tracking.TIME, Tracking.CARDIO -> l.sec > 0
  }

  // Pre-filled from the same set last time, or the last set done, or the plan's target
  // (the bottom of the range) with no weight.
  fun prefill(i: Int, last: List<Lift>, b: Block): Lift =
    last.getOrNull(i) ?: last.lastOrNull() ?: Lift(0.0, b.repsMin, b.secMin, 0.0)

  // The fields a set has, in order. The crown changes the selected one.
  enum class Field { KG, REPS, SEC, MIN, DIST }

  fun fields(t: Tracking) = when (t) {
    Tracking.WEIGHT -> listOf(Field.KG, Field.REPS)
    Tracking.REPS -> listOf(Field.REPS)
    Tracking.TIME -> listOf(Field.SEC)
    Tracking.CARDIO -> listOf(Field.MIN, Field.DIST)
  }

  // One crown step. Weight moves in the gym's smallest common jump (2.5 kg, 5 lb) and
  // snaps to it, so 81.3 becomes 82.5, not 83.8.
  fun step(l: Lift, f: Field, dir: Int, lb: Boolean): Lift = when (f) {
    Field.KG -> {
      val inc = if (lb) 5.0 else 2.5
      val shown = kgToUnit(l.kg, lb)
      val snapped = if (dir > 0) (Math.floor(shown / inc + 1e-6) + 1) * inc else (Math.ceil(shown / inc - 1e-6) - 1) * inc
      l.copy(kg = max(0.0, unitToKg(snapped, lb)).let { if (it < 1e-6) 0.0 else it })
    }
    Field.REPS -> l.copy(reps = (l.reps + dir).coerceIn(0, 999))
    Field.SEC -> l.copy(sec = (l.sec + 5 * dir).coerceIn(0, 9999))
    Field.MIN -> l.copy(sec = (l.sec + 30 * dir).coerceIn(0, 6000 * 60))
    Field.DIST -> {
      val shown = mToUnit(l.m, lb)
      l.copy(m = max(0.0, unitToM(((shown * 10).roundToInt() + dir) / 10.0, lb)))
    }
  }

  fun show(l: Lift, f: Field, lb: Boolean): String = when (f) {
    Field.KG -> if (l.kg == 0.0) "0" else weight(l.kg, lb)
    Field.REPS -> "${l.reps}"
    Field.SEC -> "${l.sec}"
    Field.MIN -> number(l.sec / 60.0)
    Field.DIST -> distance(l.m, lb)
  }

  fun unitOf(f: Field, lb: Boolean) = when (f) {
    Field.KG -> unit(lb)
    Field.REPS -> "reps"
    Field.SEC -> "s"
    Field.MIN -> "min"
    Field.DIST -> distUnit(lb)
  }

  // ---------- Building a session ----------

  fun block(item: Item, exercise: Exercise, plannedEx: String, snap: Snapshot, count: Int = item.sets): Block {
    val last = snap.last[exercise.id] ?: emptyList()
    val shell = Block(
      itemId = item.id, plannedEx = plannedEx, ex = exercise, sets = item.sets,
      repsMin = item.repsMin, repsMax = item.repsMax, secMin = item.secMin, secMax = item.secMax, rest = item.rest,
      rows = emptyList(), best = snap.best[exercise.id], last = last,
    )
    return shell.copy(rows = (0 until max(1, count)).map { Row(prefill(it, last, shell)) })
  }

  fun exerciseOf(id: String, snap: Snapshot) =
    snap.exercises[id] ?: Exercise(id, "Exercise", "", "other", Tracking.WEIGHT, null)

  // A fresh session of `day`.
  fun start(day: Day, snap: Snapshot, id: String, now: Long) = Active(
    id = id,
    dayId = day.id,
    dayName = day.name,
    startedAt = now,
    ownerSince = now,
    blocks = day.items.map { block(it, exerciseOf(it.ex, snap), it.ex, snap) },
    index = 0,
  )

  // The phone's open session, carried on here: its ticked sets, added or removed sets,
  // swaps and order, as the phone's workout screen would rebuild them, then the moment it
  // was at: the exercise on screen, the rest still running, numbers not ticked yet.
  // `since` is when the watch took it over; `now` is the clock.
  fun resume(open: OpenSession, day: Day, snap: Snapshot, since: Long, now: Long = since): Active {
    val ui = open.ui
    var blocks = day.items.map { item ->
      val exId = open.swaps[item.id] ?: item.ex
      val mine = open.sets.filter { it.ex == exId }
      val count = maxOf(1, open.counts[item.id] ?: item.sets, (mine.maxOfOrNull { it.i } ?: -1) + 1)
      val b = block(item, exerciseOf(exId, snap), item.ex, snap, count)
      val typed = ui?.lifts?.get(item.id)
      b.copy(rows = b.rows.mapIndexed { i, row ->
        mine.firstOrNull { it.i == i }?.let { Row(it.lift, it.id, it.doneAt) }
          ?: typed?.getOrNull(i)?.let { Row(it) }
          ?: row
      })
    }
    if (open.order.isNotEmpty()) {
      val at = open.order.withIndex().associate { (i, id) -> id to i }
      blocks = blocks.withIndex().sortedBy { (i, b) -> at[b.itemId] ?: (open.order.size + i) }.map { it.value }
    }
    fun place(id: String?) = blocks.indexOfFirst { it.itemId == id }.takeIf { it >= 0 }
    val first = blocks.indexOfFirst { !it.done }
    val rest = ui?.restEndsAt?.takeIf { it > now }
    val into = place(ui?.into)
    val here = place(ui?.item) ?: if (first == -1) max(0, blocks.size - 1) else first
    return Active(
      id = open.id,
      dayId = open.dayId,
      dayName = day.name,
      startedAt = open.startedAt,
      ownerSince = since,
      blocks = blocks,
      // A rest that ran out on the way has handed over to the next exercise.
      index = if (rest == null && into != null) into else here,
      restEndsAt = rest,
      restTotal = if (rest != null) ui?.restTotal ?: 0L else 0L,
      restNote = if (rest != null) ui?.restNote ?: "" else "",
      restingInto = if (rest != null) into else null,
    )
  }

  // Sets the phone logged that this session hasn't got: one ticked there in the moment
  // before "Continue here" can land just after it. A slot already ticked here is left
  // alone: the phone gives one of the two the next free number and says so next time.
  fun mergeSets(a: Active, open: OpenSession): Active {
    val known = a.blocks.flatMap { b -> b.rows.mapNotNull { it.logId } }.toSet()
    var blocks = a.blocks
    for (s in open.sets.sortedBy { it.i }) {
      if (s.id in known || s.id in a.removed) continue
      val bi = blocks.indexOfFirst { it.ex.id == s.ex }
      if (bi == -1) continue
      val rows = blocks[bi].rows.toMutableList()
      while (rows.size <= s.i) rows += Row(rows.last().lift)
      if (rows[s.i].done) continue
      rows[s.i] = Row(s.lift, s.id, s.doneAt)
      blocks = blocks.toMutableList().also { it[bi] = it[bi].copy(rows = rows) }
    }
    return if (blocks === a.blocks) a else a.copy(blocks = blocks)
  }

  // "Leg Press · set 2 of 3": what's next, for a glance (the phone, the watch face).
  fun line(a: Active): String {
    val (bi, ri) = nextSet(a.blocks, a.restingInto ?: a.index) ?: return "Every set ticked"
    val b = a.blocks[bi]
    return "${b.ex.name} · set ${ri + 1} of ${b.rows.size}"
  }

  // Exercises whose best set today beats every earlier session, as the phone counts them.
  fun bests(a: Active): Int = a.blocks.count { b ->
    val top = top(b.rows.filter { it.done }.map { it.lift }, b.ex.tracking)
    b.best != null && top != null && beats(top, b.best, b.ex.tracking)
  }

  // The set to do next: the open exercise's first unticked set, or the next open
  // exercise's (wrapping round). Null once everything is ticked.
  fun nextSet(blocks: List<Block>, index: Int): Pair<Int, Int>? {
    if (blocks.isEmpty()) return null
    val bi = blocks.indices.map { (index + it) % blocks.size }.firstOrNull { !blocks[it].done } ?: return null
    return bi to blocks[bi].active
  }

  // The next open exercise after `bi`, for "up next".
  fun nextOpen(blocks: List<Block>, bi: Int): Int? =
    blocks.indices.map { (bi + 1 + it) % blocks.size }.firstOrNull { it != bi && !blocks[it].done }

  // ---------- Plates ----------

  private val BARS_KG = listOf(20.0, 15.0, 10.0)
  private val BARS_LB = listOf(45.0, 35.0, 25.0)
  private val PLATES_KG = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)
  private val PLATES_LB = listOf(45.0, 35.0, 25.0, 10.0, 5.0, 2.5)

  fun bars(lb: Boolean) = if (lb) BARS_LB else BARS_KG

  sealed interface Loading {
    data object Under : Loading
    data object Empty : Loading
    data class Plates(val perSide: List<Double>, val makes: Double?) : Loading
  }

  // Largest plates first, in hundredths so 1.25 kg plates add up exactly. All in the
  // user's own units: a gym has one kind of plate.
  fun loadBar(total: Double, bar: Double, lb: Boolean): Loading {
    fun cents(n: Double) = (n * 100).roundToLong()
    var side = (cents(total) - cents(bar)) / 2.0
    if (side < 0) return Loading.Under
    val perSide = mutableListOf<Double>()
    for (plate in if (lb) PLATES_LB else PLATES_KG) {
      while (side >= cents(plate)) {
        perSide += plate
        side -= cents(plate)
      }
    }
    if (perSide.isEmpty()) return Loading.Empty
    val makes = if (side > 0) (cents(total) - side * 2) / 100.0 else null
    return Loading.Plates(perSide, makes)
  }

  // [20, 20, 5, 2.5] reads as "2 × 20 + 5 + 2.5".
  fun grouped(plates: List<Double>): String =
    plates.groupingBy { it }.eachCount().entries.joinToString(" + ") { (p, n) ->
      if (n > 1) "$n × ${number(p, 2)}" else number(p, 2)
    }

  // ---------- Which day ----------

  // ISO weekday, as split_day.weekday: 1 = Monday … 7 = Sunday.
  fun today(now: Long = System.currentTimeMillis()): Int {
    val c = Calendar.getInstance().apply { timeInMillis = now }
    val js = c.get(Calendar.DAY_OF_WEEK) // 1 = Sunday
    return if (js == Calendar.SUNDAY) 7 else js - 1
  }

  fun weekdayName(d: Int) = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")[(d - 1).coerceIn(0, 6)]

  // A planned day that slipped by can still be done later in the same week: the most
  // recent one before today that hasn't been trained (lib/catchUp.ts).
  fun stillOpen(snap: Snapshot, done: Set<String>, weekday: Int = today()): Day? {
    val week = snap.week
    for (i in week.indexOf(weekday) - 1 downTo 0) {
      val day = snap.days.firstOrNull { it.weekday == week[i] } ?: continue
      if (day.items.isNotEmpty() && day.id !in done) return day
    }
    return null
  }

  fun daySummary(day: Day): String {
    val n = day.items.size
    if (n == 0) return "No exercises yet"
    return "$n ${if (n == 1) "exercise" else "exercises"} · ${day.items.sumOf { it.sets }} sets"
  }
}
