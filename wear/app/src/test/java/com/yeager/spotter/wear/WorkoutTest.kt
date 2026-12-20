package com.yeager.spotter.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// The watch's rules must match the phone's. These pin the ones that are easy to get
// subtly wrong.
class WorkoutTest {
  @Test fun weightStepsSnapToTheGymJump() {
    val l = Lift(kg = 81.3, reps = 8)
    assertEquals(82.5, Workout.step(l, Workout.Field.KG, 1, lb = false).kg, 1e-9)
    assertEquals(80.0, Workout.step(l, Workout.Field.KG, -1, lb = false).kg, 1e-9)
    assertEquals(0.0, Workout.step(Lift(kg = 2.5), Workout.Field.KG, -1, lb = false).kg, 1e-9)
    // 100 lb + 5 lb, stored as kg.
    val lb = Workout.step(Lift(kg = Workout.unitToKg(100.0, true)), Workout.Field.KG, 1, lb = true)
    assertEquals("105", Workout.weight(lb.kg, true))
  }

  @Test fun bestsFollowTracking() {
    assertTrue(Workout.beats(Lift(kg = 80.0, reps = 5), Lift(kg = 77.5, reps = 10), Tracking.WEIGHT))
    assertTrue(Workout.beats(Lift(kg = 80.0, reps = 6), Lift(kg = 80.0, reps = 5), Tracking.WEIGHT))
    assertFalse(Workout.beats(Lift(kg = 80.0, reps = 5), Lift(kg = 80.0, reps = 5), Tracking.WEIGHT))
    assertTrue(Workout.beats(Lift(sec = 61), Lift(sec = 60), Tracking.TIME))
    assertTrue(Workout.beats(Lift(sec = 600, m = 2000.0), Lift(sec = 1200, m = 1900.0), Tracking.CARDIO))
  }

  @Test fun platesMatchThePhone() {
    val l = Workout.loadBar(102.5, 20.0, lb = false) as Workout.Loading.Plates
    assertEquals(listOf(25.0, 15.0, 1.25), l.perSide)
    assertNull(l.makes)
    assertEquals("2 × 20 + 5", Workout.grouped(listOf(20.0, 20.0, 5.0)))
    assertEquals(Workout.Loading.Under, Workout.loadBar(15.0, 20.0, lb = false))
    assertEquals(Workout.Loading.Empty, Workout.loadBar(20.0, 20.0, lb = false))
  }

  private fun snap(open: OpenSession? = null) = Snapshot(
    at = 1, units = "kg", restSets = null, restExercises = null, week = listOf(6, 7, 1, 2, 3, 4, 5),
    days = listOf(Day("d1", 6, "Full Body A", listOf(
      Item("i1", "squat", 3, 6, 10, 30, 60, 120),
      Item("i2", "plank", 3, 8, 12, 30, 60, 60),
    ))),
    exercises = mapOf(
      "squat" to Exercise("squat", "Barbell Squat", "legs", "barbell", Tracking.WEIGHT, "belt on"),
      "plank" to Exercise("plank", "Plank", "core", "bodyweight", Tracking.TIME, null),
      "leg-press" to Exercise("leg-press", "Leg Press", "legs", "machine", Tracking.WEIGHT, null),
    ),
    last = mapOf("squat" to listOf(Lift(kg = 80.0, reps = 8), Lift(kg = 80.0, reps = 7))),
    best = mapOf("squat" to Lift(kg = 85.0, reps = 5)),
    bars = emptyMap(), doneThisWeek = emptySet(), doneToday = emptySet(), open = open,
  )

  @Test fun prefillFromLastTimeThenThePlan() {
    val s = snap()
    val a = Workout.start(s.days[0], s, "s1", 0)
    assertEquals(listOf(80.0, 80.0, 80.0), a.blocks[0].rows.map { it.lift.kg })
    assertEquals(listOf(8, 7, 7), a.blocks[0].rows.map { it.lift.reps })
    assertEquals(30, a.blocks[1].rows[0].lift.sec) // plank: bottom of 30–60 s
  }

  @Test fun resumeKeepsThePhonesSessionAsItWas() {
    val open = OpenSession(
      id = "s1", dayId = "d1", startedAt = 0, ownerDevice = "phone", ownerSince = 0,
      sets = listOf(LoggedSet("x", "leg-press", 0, Lift(kg = 120.0, reps = 10), 5)),
      counts = mapOf("i1" to 4), swaps = mapOf("i1" to "leg-press"), order = listOf("i2", "i1"),
    )
    val a = Workout.resume(open, snap(open).days[0], snap(open), 10)
    assertEquals(listOf("i2", "i1"), a.blocks.map { it.itemId })
    val legs = a.blocks[1]
    assertEquals("leg-press", legs.ex.id)
    assertEquals("squat", legs.plannedEx)
    assertEquals(4, legs.rows.size)
    assertEquals("x", legs.rows[0].logId)
    assertEquals(0, a.index) // the plank is the first open exercise
    assertEquals(10, a.ownerSince)
  }

  private fun openAt(ui: OpenUi?, sets: List<LoggedSet> = emptyList()) = OpenSession(
    id = "s1", dayId = "d1", startedAt = 0, ownerDevice = "phone", ownerSince = 0,
    sets = sets, counts = emptyMap(), swaps = emptyMap(), order = emptyList(), ui = ui,
  )

  @Test fun resumeCarriesTheRestOn() {
    val ui = OpenUi("i1", 5_000, 90_000, "Up next: Plank.", "i2", mapOf("i1" to listOf(null, Lift(kg = 82.5, reps = 6))))
    val s = snap()
    val resting = Workout.resume(openAt(ui), s.days[0], s, since = 9_000, now = 1_000)
    assertEquals(5_000L, resting.restEndsAt)
    assertEquals(90_000L, resting.restTotal)
    assertEquals("Up next: Plank.", resting.restNote)
    assertEquals(0, resting.index)
    assertEquals(1, resting.restingInto)
    assertEquals(9_000L, resting.ownerSince)
    // Numbers typed on the phone come along; the rest is pre-filled as usual.
    assertEquals(Lift(kg = 82.5, reps = 6), resting.blocks[0].rows[1].lift)
    assertEquals(80.0, resting.blocks[0].rows[0].lift.kg, 1e-9)

    // The rest ran out on the way: straight to the exercise it was handing over to.
    val over = Workout.resume(openAt(ui), s.days[0], s, since = 9_000, now = 6_000)
    assertNull(over.restEndsAt)
    assertNull(over.restingInto)
    assertEquals(1, over.index)
  }

  @Test fun aSetTickedJustBeforeTakingOverStillArrives() {
    val s = snap()
    val a = Workout.resume(openAt(null), s.days[0], s, 1)
    val late = LoggedSet("x", "squat", 0, Lift(kg = 80.0, reps = 8), 5)
    val merged = Workout.mergeSets(a, openAt(null, listOf(late)))
    assertEquals("x", merged.blocks[0].rows[0].logId)
    // Again changes nothing, and neither does one unticked here.
    assertEquals(merged, Workout.mergeSets(merged, openAt(null, listOf(late))))
    val unticked = a.copy(removed = setOf("x"))
    assertEquals(unticked, Workout.mergeSets(unticked, openAt(null, listOf(late))))
    // A slot ticked on both: this one keeps it; the other comes back renumbered.
    val other = late.copy(id = "y")
    assertEquals("x", Workout.mergeSets(merged, openAt(null, listOf(late, other))).blocks[0].rows[0].logId)
    val moved = Workout.mergeSets(merged, openAt(null, listOf(late, other.copy(i = 3))))
    assertEquals(listOf("x", null, null, "y"), moved.blocks[0].rows.map { it.logId })
  }

  @Test fun phoneLiveParses() {
    val live = PhoneLive.parse(
      """{"v":1,"at":9,"open":{"id":"s1","dayId":"d1","startedAt":3,"owner":{"device":"phone","since":3},
        "sets":[],"counts":{},"swaps":{},"order":[],
        "ui":{"item":"i1","restEndsAt":50,"restTotal":90,"restNote":"n","into":null,"lifts":{"i1":[null,{"kg":60,"reps":8,"sec":0,"m":0}]}}},
        "owner":{"session":"s1","device":"phone","since":3}}""",
    )
    assertEquals(50L, live.open!!.ui!!.restEndsAt)
    assertNull(live.open!!.ui!!.into)
    assertEquals(listOf(null, Lift(kg = 60.0, reps = 8)), live.open!!.ui!!.lifts["i1"])
    val over = PhoneLive.parse("""{"v":1,"at":10,"open":null,"owner":{"session":"s1","device":"phone","since":4}}""")
    assertNull(over.open)
    assertEquals("s1", over.ownerSession)
  }

  @Test fun nextSetWrapsRound() {
    val s = snap()
    var a = Workout.start(s.days[0], s, "s1", 0)
    val done = a.blocks[1].copy(rows = a.blocks[1].rows.map { it.copy(logId = "y") })
    a = a.copy(blocks = listOf(a.blocks[0], done))
    assertEquals(0 to 0, Workout.nextSet(a.blocks, 1))
  }

  @Test fun snapshotParses() {
    val json = """
      {"v":1,"at":5,"units":"lb","rest":{"sets":null,"exercises":90},"week":[6,7,1,2,3,4,5],
       "days":[{"id":"d1","weekday":6,"name":"Full Body A","items":[{"id":"i1","ex":"squat","sets":3,"repsMin":6,"repsMax":10,"secMin":30,"secMax":60,"rest":120}]}],
       "exercises":{"squat":{"name":"Barbell Squat","muscle":"legs","equipment":"barbell","tracking":"weight","note":null,"custom":false}},
       "last":{"squat":[{"kg":80,"reps":8,"sec":0,"m":0}]},"best":{},"bars":{"squat":45},
       "doneThisWeek":[],"doneToday":[],
       "open":{"id":"s1","dayId":"d1","startedAt":3,"owner":{"device":"phone","since":3},"sets":[],"counts":{},"swaps":{},"order":[]}}
    """.trimIndent()
    val s = Snapshot.parse(json)
    assertTrue(s.lb)
    assertNull(s.restSets)
    assertEquals(90, s.restExercises)
    assertNull(s.exercises["squat"]!!.note)
    assertEquals(45.0, s.bars["squat"]!!, 1e-9)
    assertEquals("phone", s.open!!.ownerDevice)
  }

  @Test fun activeRoundTrips() {
    val s = snap()
    val a = Workout.start(s.days[0], s, "s1", 7).copy(restEndsAt = 99, restingInto = 1, removed = setOf("z"))
    assertEquals(a, Active.of(org.json.JSONObject(a.toJson().toString())))
  }
}
