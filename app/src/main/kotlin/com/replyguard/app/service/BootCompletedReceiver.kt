package com.replyguard.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.EngineEvent

class BootCompletedReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    val action = intent?.action ?: return
    if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
    val app = context?.applicationContext as? ReplyGuardApp ?: return
    app.reminderEngine.dispatch(EngineEvent.DeviceBooted)
  }
}
