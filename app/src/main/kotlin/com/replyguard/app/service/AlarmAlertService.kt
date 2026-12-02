package com.replyguard.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.MessageSource
import com.replyguard.app.domain.TriggerReason
import com.replyguard.app.engine.NotificationHelper

class AlarmAlertService : Service() {

  private var mediaPlayer: MediaPlayer? = null
  private var vibrator: Vibrator? = null
  private val handler = Handler(Looper.getMainLooper())
  private val autoStopRunnable = Runnable { stopSelf() }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val app = applicationContext as? ReplyGuardApp
    val settings = app?.repository?.settings?.value
    val notificationHelper = app?.notificationHelper ?: NotificationHelper(this)

    val contactName = intent?.getStringExtra(EXTRA_CONTACT_NAME) ?: "Ashima"
    val reasonName = intent?.getStringExtra(EXTRA_REASON) ?: TriggerReason.UNREPLIED_INCOMING.name
    val reason = runCatching { TriggerReason.valueOf(reasonName) }.getOrDefault(TriggerReason.UNREPLIED_INCOMING)
    val elapsedMinutes = intent?.getIntExtra(EXTRA_ELAPSED_MINUTES, 5) ?: 5
    val sourceName = intent?.getStringExtra(EXTRA_SOURCE) ?: MessageSource.WHATSAPP.name
    val source = runCatching { MessageSource.valueOf(sourceName) }.getOrDefault(MessageSource.WHATSAPP)

    val notification = notificationHelper.buildAlarmNotification(contactName, reason, elapsedMinutes, source)
    startForeground(NotificationHelper.NOTIF_ID_ALARM, notification)

    startAlarmAudio(
      ringtoneUriString = settings?.alarmRingtoneUri,
      forceAlarmStream = settings?.forceAlarmStream ?: true,
    )
    startVibration()

    handler.removeCallbacks(autoStopRunnable)
    handler.postDelayed(autoStopRunnable, MAX_RING_DURATION_MS)

    return START_NOT_STICKY
  }

  override fun onDestroy() {
    super.onDestroy()
    handler.removeCallbacks(autoStopRunnable)
    runCatching {
      mediaPlayer?.stop()
      mediaPlayer?.release()
    }
    mediaPlayer = null
    runCatching { vibrator?.cancel() }
    vibrator = null
  }

  private fun startAlarmAudio(ringtoneUriString: String?, forceAlarmStream: Boolean) {
    runCatching {
      mediaPlayer?.stop()
      mediaPlayer?.release()
    }
    mediaPlayer = null

    val uri =
      ringtoneUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    val usage =
      if (forceAlarmStream) AudioAttributes.USAGE_ALARM
      else AudioAttributes.USAGE_NOTIFICATION_RINGTONE

    runCatching {
      val player =
        MediaPlayer().apply {
          setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(usage)
              .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
              .build()
          )
          setDataSource(applicationContext, uri)
          setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
          isLooping = true
          prepare()
          start()
        }
      mediaPlayer = player
    }
  }

  private fun startVibration() {
    val vib =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        vm.defaultVibrator
      } else {
        @Suppress("DEPRECATION")
        getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
      }
    vibrator = vib

    val pattern = longArrayOf(0, 600, 400, 600, 400)
    vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
  }

  companion object {
    const val EXTRA_CONTACT_NAME = "extra_contact_name"
    const val EXTRA_REASON = "extra_reason"
    const val EXTRA_ELAPSED_MINUTES = "extra_elapsed_minutes"
    const val EXTRA_SOURCE = "extra_source"
    private const val MAX_RING_DURATION_MS = 60_000L
  }
}
