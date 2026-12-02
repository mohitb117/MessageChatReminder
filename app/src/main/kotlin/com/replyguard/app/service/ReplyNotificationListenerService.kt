package com.replyguard.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.ContactMatcher
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.domain.MessageSource
import com.replyguard.app.engine.PermissionHealthChecker

class ReplyNotificationListenerService : NotificationListenerService() {

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    if (sbn == null) return
    val source =
      when (sbn.packageName) {
        in WHATSAPP_PACKAGES -> MessageSource.WHATSAPP
        in SMS_PACKAGES -> MessageSource.SMS
        else -> return
      }

    val notification = sbn.notification ?: return
    if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
    if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

    val extras = notification.extras ?: return
    val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
    val conversationTitle =
      style?.conversationTitle?.toString()
        ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
    val isGroup = (style != null && style.isGroupConversation) || !conversationTitle.isNullOrBlank()

    val app = applicationContext as? ReplyGuardApp ?: return
    val settings = app.repository.settings.value
    if (source == MessageSource.SMS && !settings.smsEnabled) return
    if (isGroup && !settings.watchGroupChats) return

    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    val candidates = buildList {
      if (!conversationTitle.isNullOrBlank()) add(conversationTitle)
      if (!title.isNullOrBlank()) add(title)
      style?.messages?.forEach { msg ->
        msg.person?.name?.toString()?.takeIf { it.isNotBlank() }?.let { add(it) }
      }
    }

    val matched =
      candidates.firstNotNullOfOrNull { candidate ->
        ContactMatcher.matchWatchedPerson(
          candidateTitle = candidate,
          watchedNames = settings.watchedNames,
          partialMatch = settings.partialMatch,
        )
      } ?: return

    val label =
      if (isGroup && !conversationTitle.isNullOrBlank() && matched.personName != conversationTitle) {
        "${matched.personName} ($conversationTitle)"
      } else {
        matched.personName
      }

    app.reminderEngine.dispatch(
      EngineEvent.IncomingNotification(label, source),
      personKey = matched.personKey,
    )
  }

  override fun onNotificationRemoved(
    sbn: StatusBarNotification?,
    rankingMap: RankingMap?,
    reason: Int,
  ) {
    if (sbn == null) return
    if (sbn.packageName !in WHATSAPP_PACKAGES) return

    // User swiping away the notification (REASON_CANCEL) must NEVER clear the reminder.
    if (reason != REASON_APP_CANCEL && reason != REASON_APP_CANCEL_ALL) return

    val extras = sbn.notification?.extras ?: return
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return

    val app = applicationContext as? ReplyGuardApp ?: return
    val settings = app.repository.settings.value
    ContactMatcher.matchesWatchedContact(
      candidateTitle = title,
      watchedNames = settings.watchedNames,
      partialMatch = settings.partialMatch,
    ) ?: return

    val accessibilityEnabled = PermissionHealthChecker.isAccessibilityServiceEnabled(this)
    app.reminderEngine.dispatch(EngineEvent.WhatsAppNotificationCleared(accessibilityEnabled))
  }

  companion object {
    val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
    val SMS_PACKAGES =
      setOf(
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.oneplus.mms",
      )
  }
}
