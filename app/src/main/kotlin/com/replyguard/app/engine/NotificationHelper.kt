package com.replyguard.app.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import com.replyguard.app.MainActivity
import com.replyguard.app.R
import com.replyguard.app.domain.MessageSource
import com.replyguard.app.domain.TriggerReason
import com.replyguard.app.service.ReminderActionReceiver
import com.replyguard.app.ui.AlarmActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationHelper(private val context: Context) {

  private val manager =
    context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

  fun createChannels() {
    val statusChannel =
      NotificationChannel(
        CHANNEL_STATUS,
        "Reply Countdown",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "Silent countdown showing when the reply reminder will fire"
        setShowBadge(false)
      }

    val nudgeChannel =
      NotificationChannel(
        CHANNEL_NUDGE,
        "Reply Nudges",
        NotificationManager.IMPORTANCE_HIGH,
      ).apply {
        description = "High-priority repeating nudges when a reply is overdue"
        enableVibration(true)
        vibrationPattern = longArrayOf(0, 300, 150, 300)
        setSound(
          RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build(),
        )
      }

    val silentNudgeChannel =
      NotificationChannel(
        CHANNEL_SILENT_NUDGE,
        "Quiet / Call Nudges",
        NotificationManager.IMPORTANCE_DEFAULT,
      ).apply {
        description = "Visual-only nudges used during Quiet Hours or active calls"
        setSound(null, null)
        enableVibration(false)
      }

    val alarmChannel =
      NotificationChannel(
        CHANNEL_ALARM,
        "Urgent Reply Alarm",
        NotificationManager.IMPORTANCE_HIGH,
      ).apply {
        description = "Full-screen alarm alert and smartwatch buzz/ring when nudges go unanswered"
        enableVibration(true)
        vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 500)
        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        setBypassDnd(true)
        setSound(
          RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build(),
        )
      }

    manager.createNotificationChannels(
      listOf(statusChannel, nudgeChannel, silentNudgeChannel, alarmChannel)
    )
  }

  fun showCountdown(
    contactName: String,
    triggerAtMs: Long,
    reason: TriggerReason,
    source: MessageSource = MessageSource.WHATSAPP,
    personKey: String = contactName.trim().lowercase(),
  ) {
    val timeText = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(triggerAtMs))
    val appLabel = if (source == MessageSource.SMS) "SMS" else "WhatsApp"
    val openLabel = if (source == MessageSource.SMS) "Open Messages" else "Open WhatsApp"
    val offset = personOffset(personKey)
    val title =
      when (reason) {
        TriggerReason.UNREPLIED_INCOMING -> "Waiting for $appLabel reply to $contactName"
        TriggerReason.CONVERSATION_CHECK -> "Check-in set for $contactName"
      }
    val text = "Reminder at $timeText if not replied"

    val notification =
      NotificationCompat.Builder(context, CHANNEL_STATUS)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(mainActivityIntent())
        .setOngoing(false)
        .setOnlyAlertOnce(true)
        .addAction(0, "I Replied / Done", actionIntent(ReminderActionReceiver.ACTION_DONE, 1000 + offset, personKey))
        .addAction(0, openLabel, actionIntent(ReminderActionReceiver.ACTION_OPEN_WHATSAPP, 2000 + offset, personKey))
        .build()

    manager.notify(NOTIF_ID_REMINDER + offset, notification)
  }

  fun showNudge(
    contactName: String,
    reason: TriggerReason,
    elapsedMinutes: Int,
    nudgeNumber: Int,
    silentOnly: Boolean,
    source: MessageSource = MessageSource.WHATSAPP,
    personKey: String = contactName.trim().lowercase(),
  ) {
    val channelId = if (silentOnly) CHANNEL_SILENT_NUDGE else CHANNEL_NUDGE
    val appLabel = if (source == MessageSource.SMS) "SMS" else "WhatsApp"
    val openLabel = if (source == MessageSource.SMS) "Open Messages" else "Open WhatsApp"
    val offset = personOffset(personKey)
    val title =
      when (reason) {
        TriggerReason.UNREPLIED_INCOMING -> "$contactName is waiting ($appLabel • ${elapsedMinutes}m)"
        TriggerReason.CONVERSATION_CHECK -> "Check $contactName's chat (${elapsedMinutes}m)"
      }
    val body =
      when (reason) {
        TriggerReason.UNREPLIED_INCOMING ->
          "You haven't replied to $contactName on $appLabel yet. (Nudge #$nudgeNumber)"
        TriggerReason.CONVERSATION_CHECK ->
          "Make sure you didn't miss a follow-up or leave the chat with $contactName hanging."
      }

    val notification =
      NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setLocalOnly(false)
        .setOnlyAlertOnce(false)
        .setVibrate(longArrayOf(0, 300, 150, 300))
        .setContentIntent(mainActivityIntent())
        .setAutoCancel(false)
        .addAction(0, openLabel, actionIntent(ReminderActionReceiver.ACTION_OPEN_WHATSAPP, 3000 + offset, personKey))
        .addAction(0, "I Replied", actionIntent(ReminderActionReceiver.ACTION_DONE, 4000 + offset, personKey))
        .addAction(0, "Snooze 1m", actionIntent(ReminderActionReceiver.ACTION_SNOOZE, 5000 + offset, personKey))
        .build()

    manager.cancel(NOTIF_ID_REMINDER + offset)
    manager.cancel(NOTIF_ID_NUDGE + offset)
    manager.notify(NOTIF_ID_NUDGE + offset, notification)
  }

  fun buildAlarmNotification(
    contactName: String,
    reason: TriggerReason,
    elapsedMinutes: Int,
    source: MessageSource = MessageSource.WHATSAPP,
  ): Notification {
    val appLabel = if (source == MessageSource.SMS) "SMS" else "WhatsApp"
    val openLabel = if (source == MessageSource.SMS) "Open Messages" else "Open WhatsApp"
    val title =
      when (reason) {
        TriggerReason.UNREPLIED_INCOMING -> "Reply to $contactName! ($appLabel • ${elapsedMinutes}m)"
        TriggerReason.CONVERSATION_CHECK -> "Check $contactName's chat! (${elapsedMinutes}m)"
      }
    val body =
      when (reason) {
        TriggerReason.UNREPLIED_INCOMING ->
          "$contactName is waiting for your $appLabel reply."
        TriggerReason.CONVERSATION_CHECK ->
          "You left $contactName's chat — verify you didn't leave it hanging."
      }

    val fullScreenIntent =
      PendingIntent.getActivity(
        context,
        300,
        Intent(context, AlarmActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    return NotificationCompat.Builder(context, CHANNEL_ALARM)
      .setSmallIcon(R.drawable.ic_launcher_foreground)
      .setContentTitle(title)
      .setContentText(body)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setFullScreenIntent(fullScreenIntent, true)
      .setContentIntent(fullScreenIntent)
      .setOngoing(true)
      .addAction(0, openLabel, actionIntent(ReminderActionReceiver.ACTION_OPEN_WHATSAPP, 301))
      .addAction(0, "I Replied", actionIntent(ReminderActionReceiver.ACTION_DONE, 302))
      .addAction(0, "Snooze 1m", actionIntent(ReminderActionReceiver.ACTION_SNOOZE, 303))
      .build()
  }

  fun notifyAlarm(contactName: String, reason: TriggerReason, elapsedMinutes: Int) {
    manager.notify(NOTIF_ID_ALARM, buildAlarmNotification(contactName, reason, elapsedMinutes))
  }

  /**
   * Posts a separate non-ongoing alert notification so connected smartwatches (Wear OS, Galaxy
   * Watch, Garmin, etc.) buzz and ring, since foreground-service ongoing notifications are often
   * filtered out by watch companion apps.
   */
  fun notifyWatchAlert(
    contactName: String,
    reason: TriggerReason,
    elapsedMinutes: Int,
    source: MessageSource = MessageSource.WHATSAPP,
    personKey: String = contactName.trim().lowercase(),
  ) {
    val appLabel = if (source == MessageSource.SMS) "SMS" else "WhatsApp"
    val openLabel = if (source == MessageSource.SMS) "Open Messages" else "Open WhatsApp"
    val offset = personOffset(personKey)
    val title =
      when (reason) {
        TriggerReason.UNREPLIED_INCOMING -> "Reply to $contactName! ($appLabel • ${elapsedMinutes}m)"
        TriggerReason.CONVERSATION_CHECK -> "Check $contactName's chat! (${elapsedMinutes}m)"
      }
    val body =
      when (reason) {
        TriggerReason.UNREPLIED_INCOMING ->
          "$contactName is waiting for your $appLabel reply."
        TriggerReason.CONVERSATION_CHECK ->
          "You left $contactName's chat — verify you didn't leave it hanging."
      }

    val notification =
      NotificationCompat.Builder(context, CHANNEL_ALARM)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(body)
        .setPriority(NotificationCompat.PRIORITY_MAX)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setLocalOnly(false)
        .setOnlyAlertOnce(false)
        .setOngoing(false)
        .setAutoCancel(true)
        .setVibrate(longArrayOf(0, 500, 200, 500, 200, 500))
        .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
        .setContentIntent(mainActivityIntent())
        .addAction(0, openLabel, actionIntent(ReminderActionReceiver.ACTION_OPEN_WHATSAPP, 6000 + offset, personKey))
        .addAction(0, "I Replied", actionIntent(ReminderActionReceiver.ACTION_DONE, 7000 + offset, personKey))
        .addAction(0, "Snooze 1m", actionIntent(ReminderActionReceiver.ACTION_SNOOZE, 8000 + offset, personKey))
        .build()

    manager.cancel(NOTIF_ID_WATCH_ALERT + offset)
    manager.notify(NOTIF_ID_WATCH_ALERT + offset, notification)
  }

  fun cancelForPerson(personKey: String) {
    val offset = personOffset(personKey)
    manager.cancel(NOTIF_ID_REMINDER + offset)
    manager.cancel(NOTIF_ID_NUDGE + offset)
    manager.cancel(NOTIF_ID_WATCH_ALERT + offset)
  }

  fun cancelAll() {
    manager.cancelAll()
  }

  private fun personOffset(personKey: String): Int {
    return (personKey.trim().lowercase().hashCode() and 0x3FF)
  }

  private fun mainActivityIntent(): PendingIntent {
    return PendingIntent.getActivity(
      context,
      100,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun actionIntent(
    action: String,
    requestCode: Int,
    personKey: String? = null,
  ): PendingIntent {
    val intent =
      Intent(context, ReminderActionReceiver::class.java).setAction(action).apply {
        if (personKey != null) putExtra(ReminderActionReceiver.EXTRA_PERSON_KEY, personKey)
      }
    return PendingIntent.getBroadcast(
      context,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  companion object {
    const val CHANNEL_STATUS = "guard_status"
    const val CHANNEL_NUDGE = "nudge_alerts_v2"
    const val CHANNEL_SILENT_NUDGE = "silent_nudge_alerts"
    const val CHANNEL_ALARM = "alarm_alerts_v2"
    const val NOTIF_ID_REMINDER = 10000
    const val NOTIF_ID_ALARM = 1002
    const val NOTIF_ID_WATCH_ALERT = 20000
    const val NOTIF_ID_NUDGE = 30000
  }
}
