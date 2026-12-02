package com.replyguard.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.engine.PermissionHealthChecker
import com.replyguard.app.engine.WhatsAppLauncher

class ReminderActionReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    val ctx = context ?: return
    val app = ctx.applicationContext as? ReplyGuardApp ?: return
    val personKey = intent?.getStringExtra(EXTRA_PERSON_KEY)
    when (intent?.action) {
      ACTION_DONE -> app.reminderEngine.dispatch(EngineEvent.ManualDone, personKey)
      ACTION_SNOOZE -> app.reminderEngine.dispatch(EngineEvent.Snooze(1), personKey)
      ACTION_OPEN_WHATSAPP -> {
        val accEnabled = PermissionHealthChecker.isAccessibilityServiceEnabled(ctx)
        val source =
          (if (personKey != null) app.repository.personStates.value[personKey]?.source else null)
            ?: app.repository.state.value.source
        app.reminderEngine.dispatch(EngineEvent.OpenWhatsAppTapped(accEnabled), personKey)
        WhatsAppLauncher.openChatApp(ctx, source)
      }
    }
  }

  companion object {
    const val EXTRA_PERSON_KEY = "extra_person_key"
    const val ACTION_DONE = "com.replyguard.app.ACTION_DONE"
    const val ACTION_SNOOZE = "com.replyguard.app.ACTION_SNOOZE"
    const val ACTION_OPEN_WHATSAPP = "com.replyguard.app.ACTION_OPEN_WHATSAPP"
  }
}
