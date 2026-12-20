package com.yeager.spotter.wear.ui

import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.yeager.spotter.wear.Active
import com.yeager.spotter.wear.Block
import com.yeager.spotter.wear.Day
import com.yeager.spotter.wear.R
import com.yeager.spotter.wear.RestAlarm
import com.yeager.spotter.wear.Snapshot
import com.yeager.spotter.wear.Store
import com.yeager.spotter.wear.Tracking
import com.yeager.spotter.wear.Workout
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sign

// The watch's screens: Today → exercises → set ↔ rest → "locked in.", swipe right to go
// back (the session keeps running; Today offers it again).

private val EaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

private object R_ {
  const val TODAY = "today"
  const val INTRO = "intro"
  const val LIST = "list"
  const val SET = "set"
  const val MORE = "more"
  const val SWAP = "swap"
  const val PLATES = "plates"
  const val END = "end"
  const val DONE = "done"
  const val DAYS = "days"
}

@Composable
fun SpotterApp(askPermissions: (then: () -> Unit) -> Unit) {
  val nav = rememberSwipeDismissableNavController()
  SpotterTheme {
    Scaffold(timeText = { TimeText() }, modifier = Modifier.background(C.ground)) {
      SwipeDismissableNavHost(navController = nav, startDestination = R_.TODAY) {
        composable(R_.TODAY) { TodayScreen(nav, askPermissions) }
        composable(R_.DAYS) { DaysScreen(nav, askPermissions) }
        composable(R_.INTRO) { IntroScreen(nav) }
        composable(R_.LIST) { ListScreen(nav) }
        composable(R_.SET) { SetRoute(nav) }
        composable(R_.MORE) { MoreScreen(nav) }
        composable(R_.SWAP) { SwapScreen(nav) }
        composable(R_.PLATES) { PlatesScreen() }
        composable(R_.END) { EndScreen(nav) }
        composable(R_.DONE) { DoneScreen(nav) }
      }
    }
  }
}

private fun NavHostController.toWorkout() {
  navigate(R_.LIST) { popUpTo(R_.TODAY) }
  navigate(R_.SET)
}

// ---------- Today ----------

@Composable
private fun TodayScreen(nav: NavHostController, askPermissions: (() -> Unit) -> Unit) {
  val snap by Store.snapshot.collectAsStateWithLifecycle()
  val active by Store.active.collectAsStateWithLifecycle()
  val notice by Store.notice.collectAsStateWithLifecycle()
  val state = rememberScalingLazyListState()
  // The session on the phone as it would open here, to say where it is.
  val there = remember(snap, active) {
    val s = snap
    val open = s?.let { Store.openElsewhere(it) }
    val day = open?.let { o -> s.days.firstOrNull { it.id == o.dayId } }
    if (s == null || open == null || day == null) null
    else Workout.resume(open, day, s, open.ownerSince, System.currentTimeMillis())
  }

  ScalingLazyColumn(
    state = state,
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    notice?.let { text ->
      item {
        Line(text, T.caption, lines = 2, modifier = Modifier.clickable { Store.clearNotice() })
      }
    }
    val a = active
    val s = snap
    when {
      a != null -> {
        item { Line("NOW", T.label) }
        item { Line(a.dayName, T.title, lines = 2) }
        item { Line("${a.setsDone} ${if (a.setsDone == 1) "set" else "sets"} done", T.caption) }
        item { Pill("Resume", { nav.toWorkout() }, primary = true) }
      }
      s == null -> {
        item { Line("SPOTTER", T.label) }
        item { Line("Open Spotter on your phone once, with your watch nearby.", T.body, lines = 4) }
      }
      else -> {
        val weekday = Workout.today()
        val today = s.days.firstOrNull { it.weekday == weekday && it.items.isNotEmpty() }
        val doneToday = Store.doneToday(s)
        val catchUp = Workout.stillOpen(s, Store.doneThisWeek(s))
        val start = { day: Day ->
          askPermissions {
            Store.clearNotice()
            Store.start(day)
            nav.navigate(R_.INTRO)
          }
        }
        if (there != null) {
          item { Line("ON YOUR PHONE", T.label) }
          item { Line(there.dayName, T.title, lines = 2) }
          item { PhoneMoment(there) }
          item {
            Pill("Continue here", {
              askPermissions {
                Store.clearNotice()
                Store.continueOpen()
                nav.toWorkout()
              }
            }, primary = true)
          }
        } else if (today != null) {
          val done = today.id in doneToday
          item { Line("${Workout.weekdayName(weekday).uppercase()} · TODAY", T.label) }
          item { Line(today.name, T.title, lines = 2) }
          item { Line(if (done) "done today. good session." else Workout.daySummary(today), T.caption) }
          item { Pill(if (done) "Train again" else "Start", { start(today) }, primary = !done) }
          if (!done && catchUp != null) {
            item { ListRow("${Workout.weekdayName(catchUp.weekday ?: 1)}’s ${catchUp.name}", "still open · start it instead", { start(catchUp) }) }
          }
        } else if (catchUp != null) {
          item { Line("${Workout.weekdayName(weekday).uppercase()} · REST", T.label) }
          item { Line(catchUp.name, T.title, lines = 2) }
          item { Line("From ${Workout.weekdayName(catchUp.weekday ?: 1)} · ${Workout.daySummary(catchUp)}", T.caption, lines = 2) }
          item { Pill("Start", { start(catchUp) }, primary = true) }
        } else {
          item { Line("${Workout.weekdayName(weekday).uppercase()} · REST", T.label) }
          item { Line("Rest day.", T.title) }
          val next = s.week.drop(s.week.indexOf(weekday) + 1)
            .firstNotNullOfOrNull { w -> s.days.firstOrNull { it.weekday == w && it.items.isNotEmpty() } }
          if (next != null) item { Line("Next: ${next.name}, ${Workout.weekdayName(next.weekday ?: 1)}", T.caption, lines = 2) }
        }
        // One session at a time: with one open on the phone, carry that on or end it first.
        if (there == null && s.days.any { it.items.isNotEmpty() }) {
          item { Pill("Another day", { nav.navigate(R_.DAYS) }) }
        }
      }
    }
  }
}

// Where the phone's workout is right now: its rest counting down, or the set it's on.
@Composable
private fun PhoneMoment(a: Active) {
  val now = ticker(500)
  val rest = a.restEndsAt?.takeIf { it > now }
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    if (rest != null) Line("rest ${Workout.clock(rest - now)}", T.numeralS, color = C.redText)
    Line(Workout.line(a), T.caption, lines = 2)
    Line("${a.setsDone} of ${a.blocks.sumOf { it.rows.size }} sets", T.caption)
  }
}

@Composable
private fun DaysScreen(nav: NavHostController, askPermissions: (() -> Unit) -> Unit) {
  val snap by Store.snapshot.collectAsStateWithLifecycle()
  val s = snap ?: return
  val days = s.week.flatMap { w -> s.days.filter { it.weekday == w } } + s.days.filter { it.weekday == null }
  val done = Store.doneThisWeek(s)
  ScalingLazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    item { Line("START A DAY", T.label) }
    itemsIndexed(days.filter { it.items.isNotEmpty() }) { _, day ->
      ListRow(
        title = day.name,
        line = (day.weekday?.let { Workout.weekdayName(it) + " · " } ?: "") + Workout.daySummary(day),
        done = day.id in done,
        onClick = {
          askPermissions {
            Store.clearNotice()
            Store.start(day)
            nav.navigate(R_.INTRO) { popUpTo(R_.TODAY) }
          }
        },
      )
    }
  }
}

// ---------- Locked in (starting) ----------

// The logo's beats, short: in from soft focus, a small give, "locked in.", then the
// first exercise. Once per session start; skipped with reduce motion.
@Composable
private fun IntroScreen(nav: NavHostController) {
  val context = LocalContext.current
  val view = LocalView.current
  val still = remember {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
  }
  val logo = remember { Animatable(if (still) 1f else 0f) }
  val words = remember { Animatable(if (still) 1f else 0f) }
  LaunchedEffect(Unit) {
    if (!still) {
      logo.animateTo(1f, tween(700, easing = EaseOut))
      view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
      words.animateTo(1f, tween(600, easing = EaseOut))
    }
    delay(if (still) 600 else 500)
    nav.toWorkout()
  }
  Column(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Image(
      painter = painterResource(R.drawable.ic_launcher_foreground),
      contentDescription = null,
      modifier = Modifier
        .size(110.dp.s())
        .alpha(logo.value)
        .scale(1.12f - 0.12f * logo.value),
    )
    Line(
      "locked in.",
      T.numeralS.copy(letterSpacing = (8f - 6.5f * words.value).sp),
      modifier = Modifier.alpha(words.value),
    )
  }
}

// ---------- Exercises ----------

@Composable
private fun ListScreen(nav: NavHostController) {
  val active by Store.active.collectAsStateWithLifecycle()
  val a = active
  if (a == null) {
    LaunchedEffect(Unit) { nav.popBackStack(R_.TODAY, inclusive = false) }
    return
  }
  val now = ticker(1000)
  ScalingLazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    item { Line(Workout.clock(now - a.startedAt), T.label) }
    item { Line(a.dayName, T.title, lines = 2) }
    itemsIndexed(a.blocks) { i, b ->
      val done = b.rows.count { it.done }
      ListRow(
        title = b.ex.name,
        line = if (b.done) "locked in." else "$done of ${b.rows.size} sets",
        lineColor = if (b.done) C.redText else C.muted,
        active = i == a.index && !b.done,
        done = b.done,
        onClick = {
          Store.goTo(i)
          nav.navigate(R_.SET)
        },
      )
    }
    item {
      if (a.allDone) {
        Pill("Finish session", {
          Store.finish()
          nav.navigate(R_.DONE) { popUpTo(R_.TODAY) }
        }, primary = true)
      } else {
        Pill("End session", { nav.navigate(R_.END) })
      }
    }
  }
}

// ---------- Set, rest, all done ----------

@Composable
private fun SetRoute(nav: NavHostController) {
  val active by Store.active.collectAsStateWithLifecycle()
  val snap by Store.snapshot.collectAsStateWithLifecycle()
  KeepScreenOn()
  val a = active
  if (a == null) {
    LaunchedEffect(Unit) { nav.popBackStack(R_.TODAY, inclusive = false) }
    return
  }
  val lb = snap?.lb ?: false
  val now = ticker(250)
  val rest = a.restEndsAt
  when {
    rest != null && now < rest -> RestScreen(a, now, lb)
    rest != null -> LaunchedEffect(rest) {
      // Rest is up with Spotter on screen: the two buzzes, then the next set.
      RestAlarm.buzz(nav.context)
      Store.restEnded()
    }
    a.allDone -> AllDone(nav)
    a.blocks[a.index].done -> ExerciseDone(a)
    else -> SetScreen(a, a.index, lb, snap, nav)
  }
}

@Composable
private fun SetScreen(a: Active, bi: Int, lb: Boolean, snap: Snapshot?, nav: NavHostController) {
  val b = a.blocks[bi]
  val ri = b.active
  val row = b.rows[ri]
  val fields = Workout.fields(b.ex.tracking)
  var sel by remember(bi, ri) { mutableIntStateOf(0) }
  var warn by remember(bi, ri) { mutableStateOf(false) }
  var plates by remember(bi) { mutableStateOf(false) }
  val view = LocalView.current
  val focus = remember { FocusRequester() }
  var acc by remember { mutableFloatStateOf(0f) }
  LaunchedEffect(bi, ri) { focus.requestFocus() }

  val bump = { dir: Int ->
    Store.adjust(bi, ri, fields[sel], dir)
    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .onRotaryScrollEvent { e ->
        // One step per crown detent (or a short bezel turn). Up is more.
        acc += e.verticalScrollPixels
        val steps = (acc / ROTARY_STEP).toInt()
        if (steps != 0) {
          acc -= steps * ROTARY_STEP
          repeat(abs(steps)) { bump(steps.sign) }
        }
        true
      }
      .focusRequester(focus)
      .focusable()
      .padding(top = 20.dp, bottom = 6.dp, start = 14.dp, end = 14.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // The name opens the exercise's options (note, plates, sets, swap, all exercises).
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier
        .heightIn(min = 28.dp)
        .clip(RoundedCornerShape(50))
        .clickable(role = Role.Button) { nav.navigate(R_.MORE) }
        .padding(horizontal = 8.dp),
    ) {
      Line(b.ex.name, T.heading, modifier = Modifier.weight(1f, fill = false))
      Dots(C.muted)
    }
    Line("SET ${ri + 1} OF ${b.rows.size}", T.label)
    b.ex.note?.let { Line(it, T.caption, lines = 1) }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      RoundButton("−", "Less", { bump(-1) }, size = 36.dp.s())
      FieldValue(row.lift, fields[0], lb, selected = sel == 0, big = true, modifier = Modifier.weight(1f)) { sel = 0 }
      RoundButton("+", "More", { bump(1) }, size = 36.dp.s())
    }
    if (fields.size > 1) {
      FieldValue(row.lift, fields[1], lb, selected = sel == 1, big = false) { sel = 1 }
    }
    if (warn) {
      Line(
        when (b.ex.tracking) {
          Tracking.TIME -> "How long, first."
          Tracking.CARDIO -> "How many minutes, first."
          else -> "Reps first."
        },
        T.caption,
        color = C.redText,
      )
    } else if (b.ex.equipment == "barbell" && row.lift.kg > 0) {
      PlateLine(b, row.lift.kg, lb, snap, plates) { plates = true }
    } else {
      val last = Workout.top(b.last, b.ex.tracking)
      if (last != null) Line("last time ${Workout.lift(last, b.ex.tracking, lb)}", T.caption)
    }
    Gap(4.dp)
    LogButton(size = 48.dp.s(), onClick = {
      when (Store.log(bi)) {
        Store.Logged.MISSING -> {
          warn = true
          view.performHapticFeedback(HapticFeedbackConstants.REJECT)
        }
        Store.Logged.NONE -> Unit
        else -> view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
      }
    })
  }
}

private const val ROTARY_STEP = 36f

// One number of a set. The selected one is what the crown changes.
@Composable
private fun FieldValue(
  lift: com.yeager.spotter.wear.Lift,
  field: Workout.Field,
  lb: Boolean,
  selected: Boolean,
  big: Boolean,
  modifier: Modifier = Modifier,
  onSelect: () -> Unit,
) {
  val color = if (selected) C.ink else C.muted
  val prefix = if (!big && field == Workout.Field.REPS) "× " else ""
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .clickable(role = Role.Button, onClick = onSelect)
      .padding(horizontal = 4.dp),
  ) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center) {
      Numeral(
        prefix + Workout.show(lift, field, lb),
        if (big) T.numeral else T.numeralS,
        color = color,
        modifier = Modifier.weight(1f, fill = false),
      )
      Line(" " + Workout.unitOf(field, lb), T.caption, color = C.muted)
    }
    // The selected number's mark: a short slanted bar, the logo's cut.
    Box(
      Modifier
        .padding(top = 2.dp)
        .width(if (selected) 18.dp else 0.dp)
        .height(2.dp)
        .background(if (selected) C.ink else C.ground),
    )
  }
}

@Composable
private fun PlateLine(b: Block, kg: Double, lb: Boolean, snap: Snapshot?, shown: Boolean, onShow: () -> Unit) {
  val bars = Workout.bars(lb)
  var bar by remember(b.ex.id) { mutableStateOf(snap?.bars?.get(b.ex.id)?.takeIf { it in bars } ?: bars[0]) }
  val view = LocalView.current
  if (!shown) {
    Line("plates", T.caption, color = C.ink, modifier = Modifier.clickable(role = Role.Button, onClick = onShow).padding(4.dp))
    return
  }
  val total = Workout.kgToUnit(kg, lb)
  val detail = when (val l = Workout.loadBar(total, bar, lb)) {
    Workout.Loading.Under -> "lighter than the bar"
    Workout.Loading.Empty -> "nothing on it"
    is Workout.Loading.Plates -> "each side ${Workout.grouped(l.perSide)}" + (l.makes?.let { " · makes ${Workout.number(it, 2)}" } ?: "")
  }
  Line(
    "${Workout.number(bar)} ${Workout.unit(lb)} bar · $detail",
    T.caption,
    color = C.ink,
    lines = 2,
    modifier = Modifier.clickable(role = Role.Button) {
      bar = bars[(bars.indexOf(bar) + 1) % bars.size]
      view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    },
  )
}

@Composable
private fun RestScreen(a: Active, now: Long, lb: Boolean) {
  val ends = a.restEndsAt ?: return
  val left = ends - now
  val view = LocalView.current
  val secs = ((left + 999) / 1000).toInt()
  // The last three seconds tick on the wrist.
  LaunchedEffect(secs) { if (secs in 1..3) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
  val progress = if (a.restTotal > 0) (left.toFloat() / a.restTotal).coerceIn(0f, 1f) else 0f
  Box(Modifier.fillMaxSize()) {
    CircularProgressIndicator(
      progress = progress,
      modifier = Modifier.fillMaxSize().padding(2.dp),
      startAngle = 290f,
      endAngle = 250f,
      indicatorColor = C.ink,
      trackColor = C.raised,
      strokeWidth = 4.dp,
    )
    Column(
      modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      if (now < a.bestUntil) Line("new best.", T.numeralS.copy(fontSize = 13.sp), color = C.redText)
      else Line("REST", T.label)
      Numeral(Workout.clock(left), T.numeral.copy(fontSize = 34.sp), modifier = Modifier.fillMaxWidth())
      if (a.restNote.isNotEmpty()) Line(a.restNote, T.caption, lines = 2)
      Gap(8.dp)
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth(0.86f)) {
        Pill("+15 s", { Store.addRest() }, modifier = Modifier.weight(1f))
        Pill("Skip", {
          view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
          Store.skipRest()
        }, primary = true, modifier = Modifier.weight(1f))
      }
    }
  }
}

// This exercise is done but others aren't (picked from the list).
@Composable
private fun ExerciseDone(a: Active) {
  val next = Workout.nextOpen(a.blocks, a.index)
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Line(a.blocks[a.index].ex.name, T.heading)
    Line("locked in.", T.numeralS, color = C.redText)
    Gap(10.dp)
    if (next != null) Pill("Next: ${a.blocks[next].ex.name}", { Store.goTo(next) }, primary = true)
  }
}

@Composable
private fun AllDone(nav: NavHostController) {
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Line("locked in.", T.numeralS.copy(fontSize = 20.sp), color = C.redText)
    Line("Every set ticked.", T.caption)
    Gap(12.dp)
    Pill("Finish session", {
      Store.finish()
      nav.navigate(R_.DONE) { popUpTo(R_.TODAY) }
    }, primary = true)
  }
}

// ---------- Options for the exercise on screen ----------

@Composable
private fun MoreScreen(nav: NavHostController) {
  val active by Store.active.collectAsStateWithLifecycle()
  val snap by Store.snapshot.collectAsStateWithLifecycle()
  val a = active ?: return
  val bi = a.index
  val b = a.blocks.getOrNull(bi) ?: return
  val lb = snap?.lb ?: false
  val ticked = b.rows.withIndex().filter { it.value.done }
  ScalingLazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    item { Line(b.ex.name, T.title, lines = 2) }
    item { Line(Workout.scheme(b), T.caption) }
    b.ex.note?.let { note -> item { Line(note, T.body, lines = 6) } }
    if (b.plannedEx != b.ex.id) {
      item { Line("instead of ${snap?.exercises?.get(b.plannedEx)?.name ?: "the plan"}, today only", T.caption, lines = 2) }
    }
    if (b.ex.equipment == "barbell") item { Pill("Plates", { nav.navigate(R_.PLATES) }) }
    item { Pill("Add set", { Store.addSet(bi); nav.popBackStack() }) }
    if (b.rows.size > 1 && !b.rows.last().done) {
      item { Pill("Remove last set", { Store.removeSet(bi); nav.popBackStack() }) }
    }
    if (ticked.isEmpty()) item { Pill("Swap exercise", { nav.navigate(R_.SWAP) }) }
    ticked.forEach { (ri, row) ->
      item {
        ListRow(
          title = "Set ${ri + 1} · ${Workout.lift(row.lift, b.ex.tracking, lb)}",
          line = "tap to untick",
          done = true,
          onClick = { Store.untick(bi, ri) },
        )
      }
    }
    item { Pill("All exercises", { nav.popBackStack(R_.LIST, inclusive = false) }) }
  }
}

@Composable
private fun SwapScreen(nav: NavHostController) {
  val active by Store.active.collectAsStateWithLifecycle()
  val snap by Store.snapshot.collectAsStateWithLifecycle()
  val a = active ?: return
  val s = snap ?: return
  val bi = a.index
  val b = a.blocks.getOrNull(bi) ?: return
  val taken = a.blocks.filterIndexed { i, _ -> i != bi }.map { it.ex.id }.toSet()
  // Same muscle first: that's usually the machine next to the one that's taken.
  val options = s.exercises.values
    .filter { it.id != b.ex.id && it.id !in taken }
    .sortedWith(compareBy({ it.muscle != b.ex.muscle }, { it.name }))
  ScalingLazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    item { Line("SWAP FOR TODAY", T.label) }
    if (b.ex.id != b.plannedEx) {
      s.exercises[b.plannedEx]?.let { planned ->
        item {
          ListRow(planned.name, "back to the plan", {
            Store.swap(bi, planned.id)
            nav.popBackStack(R_.SET, inclusive = false)
          })
        }
      }
    }
    itemsIndexed(options) { _, e ->
      ListRow(e.name, e.muscle, {
        Store.swap(bi, e.id)
        nav.popBackStack(R_.SET, inclusive = false)
      })
    }
  }
}

@Composable
private fun PlatesScreen() {
  val active by Store.active.collectAsStateWithLifecycle()
  val snap by Store.snapshot.collectAsStateWithLifecycle()
  val a = active ?: return
  val b = a.blocks.getOrNull(a.index) ?: return
  val lb = snap?.lb ?: false
  val row = b.rows.getOrNull(b.active) ?: b.rows.last()
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Line("PLATES", T.label)
    Numeral("${Workout.weight(row.lift.kg, lb)} ${Workout.unit(lb)}", T.numeral)
    PlateLine(b, row.lift.kg, lb, snap, shown = true) {}
    Line("tap to change the bar", T.caption, color = C.faint)
  }
}

@Composable
private fun EndScreen(nav: NavHostController) {
  val active by Store.active.collectAsStateWithLifecycle()
  val a = active ?: return
  val any = a.setsDone > 0
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Line("End session?", T.title)
    Line(if (any) "Your ticked sets are saved." else "Nothing is ticked yet, so it won’t be kept.", T.caption, lines = 3)
    Pill("End", {
      Store.finish()
      if (any) nav.navigate(R_.DONE) { popUpTo(R_.TODAY) } else nav.popBackStack(R_.TODAY, inclusive = false)
    }, primary = true)
    Pill("Keep going", { nav.popBackStack() })
  }
}

// ---------- Finished ----------

@Composable
private fun DoneScreen(nav: NavHostController) {
  val finished by Store.finished.collectAsStateWithLifecycle()
  val f = finished
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Line("good session.", T.caption)
    if (f != null) {
      Row(verticalAlignment = Alignment.Bottom) {
        Numeral("${f.minutes}", T.numeral)
        Line(" min", T.caption)
      }
      Line("${f.exercises} ${if (f.exercises == 1) "exercise" else "exercises"} · ${f.sets} sets", T.caption)
      f.avgBpm?.let { Line("avg $it bpm", T.caption) }
      if (f.bests > 0) Line("${f.bests} new ${if (f.bests == 1) "best" else "bests"}", T.caption, color = C.redText)
    }
    Gap(10.dp)
    Pill("Done", {
      Store.clearFinished()
      nav.popBackStack(R_.TODAY, inclusive = false)
    }, primary = true)
    Line("Syncs when your phone is near.", T.caption.copy(fontSize = 10.sp), color = C.faint, lines = 2)
  }
}

// ---------- Helpers ----------

@Composable
private fun ticker(everyMs: Long): Long {
  var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(everyMs) {
    while (true) {
      now = System.currentTimeMillis()
      delay(everyMs)
    }
  }
  return now
}

// Sets and rest keep the screen on: a glance, not a wrist flick, between sets.
@Composable
private fun KeepScreenOn() {
  val view = LocalView.current
  DisposableEffect(view) {
    view.keepScreenOn = true
    onDispose { view.keepScreenOn = false }
  }
}
