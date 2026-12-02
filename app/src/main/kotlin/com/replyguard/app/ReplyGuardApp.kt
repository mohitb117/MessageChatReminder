package com.replyguard.app

import android.app.Application
import android.provider.Telephony
import com.replyguard.app.data.GuardRepository
import com.replyguard.app.engine.AlarmScheduler
import com.replyguard.app.engine.NotificationHelper
import com.replyguard.app.engine.PermissionHealthChecker
import com.replyguard.app.engine.ReminderEngine
import com.replyguard.app.service.SmsSentObserver

class ReplyGuardApp : Application() {

  lateinit var repository: GuardRepository
    private set

  lateinit var notificationHelper: NotificationHelper
    private set

  lateinit var alarmScheduler: AlarmScheduler
    private set

  lateinit var reminderEngine: ReminderEngine
    private set

  private var smsSentObserver: SmsSentObserver? = null

  override fun onCreate() {
    super.onCreate()
    instance = this
    repository = GuardRepository(this)
    notificationHelper = NotificationHelper(this)
    notificationHelper.createChannels()
    alarmScheduler = AlarmScheduler(this)
    reminderEngine =
      ReminderEngine(
        context = this,
        repository = repository,
        alarmScheduler = alarmScheduler,
        notificationHelper = notificationHelper,
      )
    ensureSmsObserverRegistered()
  }

  fun ensureSmsObserverRegistered() {
    if (smsSentObserver != null) return
    if (!PermissionHealthChecker.hasSmsPermissions(this)) return
    val observer = SmsSentObserver(this)
    contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
    smsSentObserver = observer
  }

  companion object {
    lateinit var instance: ReplyGuardApp
      private set
  }
}
