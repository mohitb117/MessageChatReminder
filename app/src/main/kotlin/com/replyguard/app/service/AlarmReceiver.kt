package com.replyguard.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.EngineEvent

class AlarmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    val app = context?.applicationContext as? ReplyGuardApp ?: return
    app.reminderEngine.dispatch(EngineEvent.AlarmFired)
  }
}
