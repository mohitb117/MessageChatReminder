package com.replyguard.app.service

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.ContactMatcher
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.domain.MessageSource

class SmsSentObserver(private val context: Context) :
  ContentObserver(Handler(Looper.getMainLooper())) {

  private var lastSeenSentId: Long = queryLatestSentId()

  override fun onChange(selfChange: Boolean) {
    super.onChange(selfChange)
    val app = context.applicationContext as? ReplyGuardApp ?: return
    val settings = app.repository.settings.value
    if (!settings.smsEnabled) return

    runCatching {
      context.contentResolver.query(
        Telephony.Sms.Sent.CONTENT_URI,
        arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS),
        "${Telephony.Sms._ID} > ?",
        arrayOf(lastSeenSentId.toString()),
        "${Telephony.Sms._ID} DESC LIMIT 5",
      )?.use { cursor ->
        var maxId = lastSeenSentId
        while (cursor.moveToNext()) {
          val id = cursor.getLong(0)
          val address = cursor.getString(1).orEmpty()
          if (id > maxId) maxId = id

          val displayName = SmsReceiver.resolveContactName(context, address) ?: address
          val matched =
            ContactMatcher.matchWatchedPerson(
              candidateTitle = displayName,
              watchedNames = settings.watchedNames,
              partialMatch = settings.partialMatch,
            )
          if (matched != null) {
            app.reminderEngine.dispatch(
              EngineEvent.OutgoingReplyDetected(MessageSource.SMS),
              personKey = matched.personKey,
            )
          }
        }
        lastSeenSentId = maxId
      }
    }
  }

  private fun queryLatestSentId(): Long {
    return runCatching {
      context.contentResolver.query(
        Telephony.Sms.Sent.CONTENT_URI,
        arrayOf(Telephony.Sms._ID),
        null,
        null,
        "${Telephony.Sms._ID} DESC LIMIT 1",
      )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getLong(0) else 0L
      } ?: 0L
    }.getOrDefault(0L)
  }
}
