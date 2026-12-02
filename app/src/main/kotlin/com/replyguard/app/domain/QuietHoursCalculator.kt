package com.replyguard.app.domain

import java.util.Calendar

object QuietHoursCalculator {

  fun isQuietHoursActive(settings: GuardSettings, nowMs: Long): Boolean {
    if (!settings.quietHoursEnabled) return false
    val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
    val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    return isMinuteInWindow(minuteOfDay, settings.quietStartMinutes, settings.quietEndMinutes)
  }

  fun isMinuteInWindow(minuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean {
    if (startMinute == endMinute) return false
    return if (startMinute < endMinute) {
      minuteOfDay in startMinute until endMinute
    } else {
      minuteOfDay >= startMinute || minuteOfDay < endMinute
    }
  }
}
