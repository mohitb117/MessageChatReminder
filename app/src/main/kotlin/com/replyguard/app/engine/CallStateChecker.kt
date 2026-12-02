package com.replyguard.app.engine

import android.content.Context
import android.media.AudioManager

object CallStateChecker {
  fun isInActiveCall(context: Context): Boolean {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
    return when (audioManager.mode) {
      AudioManager.MODE_IN_CALL,
      AudioManager.MODE_IN_COMMUNICATION,
      AudioManager.MODE_RINGTONE -> true
      else -> false
    }
  }
}
