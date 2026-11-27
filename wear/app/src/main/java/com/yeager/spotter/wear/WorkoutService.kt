package com.yeager.spotter.wear

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import java.time.Instant

// Runs while a session is open on the watch:
// - the Ongoing Activity: the session on the watch face and in recents, one tap back in;
// - heart rate through Health Services (a weightlifting exercise), if allowed;
// - keeps Spotter alive with the screen off, so the rest alarm finds it.
class WorkoutService : LifecycleService() {
  private var exercising = false
  private var heartAllowed = false

  override fun onCreate() {
    super.onCreate()
    Store.init(this)
    heartAllowed = canReadHeart(this)
    channel()
    val first = notification(Store.active.value).build()
    if (Build.VERSION.SDK_INT >= 34) {
      // Health when heart rate is allowed (Android needs the permission for that type).
      val type = if (heartAllowed) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
      ServiceCompat.startForeground(this, NOTIFICATION_ID, first, type)
    } else {
      startForeground(NOTIFICATION_ID, first)
    }
    lifecycleScope.launch {
      Store.active.collectLatest { a ->
        if (a == null) {
          stop()
          return@collectLatest
        }
        show(a)
      }
    }
    if (heartAllowed) lifecycleScope.launch { startHeart() }
  }

  private fun channel() {
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, getString(R.string.channel_workout), NotificationManager.IMPORTANCE_LOW).apply {
        setShowBadge(false)
      },
    )
  }

  private fun line(a: Active?): String {
    if (a == null) return "Session"
    val rest = a.restEndsAt
    if (rest != null && rest > System.currentTimeMillis()) return a.restNote.ifEmpty { "Rest" }
    val next = Workout.nextSet(a.blocks, a.index) ?: return "Every set ticked"
    val b = a.blocks[next.first]
    return "${b.ex.name} · set ${next.second + 1} of ${b.rows.size}"
  }

  private fun notification(a: Active?): NotificationCompat.Builder {
    val open = PendingIntent.getActivity(
      this, 0,
      Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    return NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.ic_spotter)
      .setContentTitle(a?.dayName ?: "Spotter")
      .setContentText(line(a))
      .setColor(0xFFE70B16.toInt())
      .setCategory(NotificationCompat.CATEGORY_WORKOUT)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setContentIntent(open)
  }

  // The watch face shows the rest counting down, else the session's clock.
  private fun show(a: Active) {
    val builder = notification(a)
    val toElapsed = { wall: Long -> SystemClock.elapsedRealtime() + (wall - System.currentTimeMillis()) }
    val rest = a.restEndsAt?.takeIf { it > System.currentTimeMillis() }
    val status = if (rest != null) {
      Status.Builder().addTemplate("rest #t#").addPart("t", Status.TimerPart(toElapsed(rest))).build()
    } else {
      Status.Builder().addTemplate("#t# · ${line(a)}").addPart("t", Status.StopwatchPart(toElapsed(a.startedAt))).build()
    }
    OngoingActivity.Builder(this, NOTIFICATION_ID, builder)
      .setStaticIcon(R.drawable.ic_spotter)
      .setTouchIntent(builder.build().contentIntent)
      .setStatus(status)
      .setCategory(NotificationCompat.CATEGORY_WORKOUT)
      .build()
      .apply(this)
    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
  }

  // ---------- Heart rate ----------

  private val callback = object : ExerciseUpdateCallback {
    override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
      val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
      for (point in update.latestMetrics.getData(DataType.HEART_RATE_BPM)) {
        Store.addHeart(point.getTimeInstant(boot).toEpochMilli(), point.value.toInt())
      }
    }

    override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) {}

    override fun onRegistered() {}

    override fun onRegistrationFailed(throwable: Throwable) {}

    override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) {}
  }

  private suspend fun startHeart() {
    runCatching {
      val client = HealthServices.getClient(this).exerciseClient
      val caps = client.getCapabilitiesAsync().await()
      val type = listOf(ExerciseType.WEIGHTLIFTING, ExerciseType.STRENGTH_TRAINING, ExerciseType.WORKOUT)
        .firstOrNull { it in caps.supportedExerciseTypes } ?: return
      val supported = caps.getExerciseTypeCapabilities(type).supportedDataTypes
      if (DataType.HEART_RATE_BPM !in supported) return
      client.setUpdateCallback(callback)
      client.startExerciseAsync(
        ExerciseConfig.builder(type)
          .setDataTypes(setOf(DataType.HEART_RATE_BPM))
          .setIsAutoPauseAndResumeEnabled(false)
          .setIsGpsEnabled(false)
          .build(),
      ).await()
      exercising = true
    }
  }

  private fun stop() {
    if (exercising) {
      exercising = false
      val client = HealthServices.getClient(this).exerciseClient
      runCatching {
        client.endExerciseAsync()
        client.clearUpdateCallbackAsync(callback)
      }
    }
    running = false
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onDestroy() {
    running = false
    super.onDestroy()
  }

  companion object {
    private const val CHANNEL = "workout"
    private const val NOTIFICATION_ID = 7
    private var running = false

    fun canReadHeart(context: Context): Boolean {
      val permission = if (Build.VERSION.SDK_INT >= 36) "android.permission.health.READ_HEART_RATE" else Manifest.permission.BODY_SENSORS
      return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    // Started with a session, gone with it.
    fun sync(context: Context, open: Boolean) {
      if (open == running) return
      running = open
      if (open) {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, WorkoutService::class.java)) }
      }
      // Stopping: the service watches Store.active and stops itself.
    }
  }
}
