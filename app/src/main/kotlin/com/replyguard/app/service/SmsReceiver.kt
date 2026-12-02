package com.replyguard.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.ContactMatcher
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.domain.MessageSource

class SmsReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context?, intent: Intent?) {
    val ctx = context ?: return
    if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
    val app = ctx.applicationContext as? ReplyGuardApp ?: return
    val settings = app.repository.settings.value
    if (!settings.smsEnabled) return

    val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
    val senderAddress = messages?.firstOrNull()?.originatingAddress ?: return
    val displayName = resolveContactName(ctx, senderAddress) ?: senderAddress

    val matched =
      ContactMatcher.matchWatchedPerson(
        candidateTitle = displayName,
        watchedNames = settings.watchedNames,
        partialMatch = settings.partialMatch,
      ) ?: return

    app.reminderEngine.dispatch(
      EngineEvent.IncomingNotification(matched.personName, MessageSource.SMS),
      personKey = matched.personKey,
    )
  }

  companion object {
    fun resolveContactName(context: Context, phoneNumber: String): String? {
      if (phoneNumber.isBlank()) return null
      val uri =
        Uri.withAppendedPath(
          ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
          Uri.encode(phoneNumber),
        )
      return runCatching {
        context.contentResolver.query(
          uri,
          arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
          null,
          null,
          null,
        )?.use { cursor ->
          if (cursor.moveToFirst()) cursor.getString(0) else null
        }
      }.getOrNull()
    }
  }
}
