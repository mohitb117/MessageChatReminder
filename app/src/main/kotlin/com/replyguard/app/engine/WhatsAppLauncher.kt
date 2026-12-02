package com.replyguard.app.engine

import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.replyguard.app.domain.MessageSource

object WhatsAppLauncher {
  private val PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")

  fun openChatApp(context: Context, source: MessageSource): Boolean {
    return when (source) {
      MessageSource.WHATSAPP -> launchWhatsApp(context)
      MessageSource.SMS -> launchSmsApp(context)
    }
  }

  fun launchWhatsApp(context: Context): Boolean {
    val pm = context.packageManager
    for (pkg in PACKAGES) {
      val intent = pm.getLaunchIntentForPackage(pkg)
      if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
        return true
      }
    }
    return false
  }

  fun launchSmsApp(context: Context): Boolean {
    val defaultSmsPkg = Telephony.Sms.getDefaultSmsPackage(context)
    if (!defaultSmsPkg.isNullOrBlank()) {
      val intent = context.packageManager.getLaunchIntentForPackage(defaultSmsPkg)
      if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
        return true
      }
    }
    val fallback =
      Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_APP_MESSAGING)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    return runCatching {
      context.startActivity(fallback)
      true
    }.getOrDefault(false)
  }
}
