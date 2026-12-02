package com.replyguard.app.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.replyguard.app.MainActivity
import com.replyguard.app.service.AlarmReceiver

class AlarmScheduler(private val context: Context) {

  private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

  fun scheduleExact(triggerAtMs: Long) {
    val alarmIntent =
      PendingIntent.getBroadcast(
        context,
        REQUEST_CODE_ALARM,
        Intent(context, AlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val showIntent =
      PendingIntent.getActivity(
        context,
        REQUEST_CODE_SHOW,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
      alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, alarmIntent)
      return
    }

    val info = AlarmManager.AlarmClockInfo(triggerAtMs, showIntent)
    alarmManager.setAlarmClock(info, alarmIntent)
  }

  fun cancel() {
    val alarmIntent =
      PendingIntent.getBroadcast(
        context,
        REQUEST_CODE_ALARM,
        Intent(context, AlarmReceiver::class.java),
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
      )
    if (alarmIntent != null) {
      alarmManager.cancel(alarmIntent)
      alarmIntent.cancel()
    }
  }

  fun canScheduleExactAlarms(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      alarmManager.canScheduleExactAlarms()
    } else {
      true
    }
  }

  companion object {
    private const val REQUEST_CODE_ALARM = 4001
    private const val REQUEST_CODE_SHOW = 4002
  }
}
