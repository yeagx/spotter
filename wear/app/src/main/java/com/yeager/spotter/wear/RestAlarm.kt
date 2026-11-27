package com.yeager.spotter.wear

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

// The end of a rest, on time even with the screen off: an exact alarm that buzzes twice
// (the phone's pattern) and moves the session on to the next set.
object RestAlarm {
  private var scheduled: Long? = null

  private fun intent(context: Context) = PendingIntent.getBroadcast(
    context,
    1,
    Intent(context, RestAlarmReceiver::class.java),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
  )

  fun sync(context: Context, endsAt: Long?) {
    if (endsAt == scheduled) return
    scheduled = endsAt
    val alarms = context.getSystemService(AlarmManager::class.java) ?: return
    val pi = intent(context)
    if (endsAt == null || endsAt <= System.currentTimeMillis()) {
      alarms.cancel(pi)
      return
    }
    val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
    if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAt, pi)
    else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAt, pi)
  }

  fun buzz(context: Context, pattern: LongArray = longArrayOf(0, 350, 250, 350)) {
    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
      @Suppress("DEPRECATION")
      context.getSystemService(Vibrator::class.java)
    } ?: return
    vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
  }

  fun tick(context: Context) = buzz(context, longArrayOf(0, 30))
}

class RestAlarmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    Store.init(context)
    val ends = Store.active.value?.restEndsAt ?: return
    if (System.currentTimeMillis() < ends - 1000) return // moved by +15 s since
    RestAlarm.buzz(context)
    Store.restEnded()
  }
}
