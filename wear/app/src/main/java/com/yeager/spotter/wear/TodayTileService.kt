package com.yeager.spotter.wear

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future

// Today's workout as a Tile: the day, its size, and one tap to start (or to get back to
// a session that's running). Tiles can't use app fonts, so the numbers are the system's.
class TodayTileService : TileService() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
    scope.future {
      Store.init(this@TodayTileService)
      TileBuilders.Tile.Builder()
        .setResourcesVersion(RESOURCES)
        .setFreshnessIntervalMillis(30 * 60 * 1000L)
        .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout()))
        .build()
    }

  override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
    scope.future { ResourceBuilders.Resources.Builder().setVersion(RESOURCES).build() }

  override fun onDestroy() {
    super.onDestroy()
    scope.cancel()
  }

  private fun layout(): LayoutElementBuilders.LayoutElement {
    val active = Store.active.value
    val snap = Store.snapshot.value
    val open = snap?.let { Store.openElsewhere(it) }
    val openDay = open?.let { o -> snap.days.firstOrNull { it.id == o.dayId } }
    val (label, title, line, button) = when {
      active != null -> Quad("NOW", active.dayName, "${active.setsDone} sets done", "Resume")
      snap == null -> Quad("SPOTTER", "Open Spotter", "on your phone once", null)
      open != null && openDay != null -> Quad("ON YOUR PHONE", openDay.name, "${open.sets.size} sets done", "Continue")
      else -> {
        val weekday = Workout.today()
        val day = snap.days.firstOrNull { it.weekday == weekday && it.items.isNotEmpty() }
        val done = Store.doneToday(snap)
        val catchUp = Workout.stillOpen(snap, Store.doneThisWeek(snap))
        when {
          day != null && day.id in done -> Quad("TODAY", day.name, "done. good session.", null)
          day != null -> Quad("TODAY", day.name, Workout.daySummary(day), "Start")
          catchUp != null -> Quad("STILL OPEN", catchUp.name, Workout.daySummary(catchUp), "Start")
          else -> Quad(Workout.weekdayName(weekday).uppercase(), "Rest day.", "", null)
        }
      }
    }
    val col = Column.Builder()
      .setWidth(expand())
      .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
      .addContent(text(label, 11f, MUTED))
      .addContent(Spacer.Builder().setHeight(dp(4f)).build())
      .addContent(text(title, 18f, INK, bold = true))
    if (line.isNotEmpty()) {
      col.addContent(Spacer.Builder().setHeight(dp(2f)).build()).addContent(text(line, 13f, MUTED))
    }
    if (button != null) {
      col.addContent(Spacer.Builder().setHeight(dp(12f)).build())
      col.addContent(
        Box.Builder()
          .setWidth(dp(96f))
          .setHeight(dp(44f))
          .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
          .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
          .setModifiers(
            ModifiersBuilders.Modifiers.Builder()
              .setBackground(
                ModifiersBuilders.Background.Builder()
                  .setColor(argb(RED))
                  .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(22f)).build())
                  .build(),
              )
              .setClickable(open())
              .build(),
          )
          .addContent(text(button, 14f, INK, bold = true))
          .build(),
      )
    }
    return Box.Builder()
      .setWidth(expand())
      .setHeight(expand())
      .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
      .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open()).build())
      .addContent(col.build())
      .build()
  }

  private fun open() = ModifiersBuilders.Clickable.Builder()
    .setId("open")
    .setOnClick(
      ActionBuilders.LaunchAction.Builder()
        .setAndroidActivity(
          ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(MainActivity::class.java.name)
            .build(),
        )
        .build(),
    )
    .build()

  private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = Text.Builder()
    .setText(s)
    .setMaxLines(1)
    .setFontStyle(
      FontStyle.Builder()
        .setSize(sp(size))
        .setColor(argb(color))
        .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL)
        .build(),
    )
    .build()

  private data class Quad(val a: String, val b: String, val c: String, val d: String?)

  companion object {
    private const val RESOURCES = "1"
    private const val INK = 0xFFFFFFFF.toInt()
    private const val MUTED = 0xFF9A9A9A.toInt()
    private const val RED = 0xFFE70B16.toInt()

    fun refresh(context: Context) {
      runCatching { getUpdater(context).requestUpdate(TodayTileService::class.java) }
    }
  }
}
