package com.replyguard.app.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.replyguard.app.data.GuardRepository
import com.replyguard.app.domain.EngineAction
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.domain.MultiPersonCoordinator
import com.replyguard.app.domain.QuietHoursCalculator
import com.replyguard.app.domain.TargetedAction
import com.replyguard.app.service.AlarmAlertService

class ReminderEngine(
  private val context: Context,
  val repository: GuardRepository,
  val alarmScheduler: AlarmScheduler,
  val notificationHelper: NotificationHelper,
) {
  private val lock = Any()

  fun dispatch(event: EngineEvent, personKey: String? = null) {
    synchronized(lock) {
      val nowMs = System.currentTimeMillis()
      val currentStates = repository.personStates.value
      val settings = repository.settings.value
      val isQuiet = QuietHoursCalculator.isQuietHoursActive(settings, nowMs)
      val isInCall = CallStateChecker.isInActiveCall(context)

      val result =
        MultiPersonCoordinator.reduce(
          states = currentStates,
          settings = settings,
          event = event,
          personKey = personKey,
          nowMs = nowMs,
          isQuietHours = isQuiet,
          isInCall = isInCall,
        )

      repository.savePersonStates(result.newStates)
      executeActions(
        actions = result.actions,
        nextEarliestAlarmMs = result.nextEarliestAlarmMs,
        shouldCancelAlarm = result.shouldCancelAlarm,
        nowMs = nowMs,
      )
    }
  }

  private fun executeActions(
    actions: List<TargetedAction>,
    nextEarliestAlarmMs: Long?,
    shouldCancelAlarm: Boolean,
    nowMs: Long,
  ) {
    if (shouldCancelAlarm) {
      alarmScheduler.cancel()
    } else if (nextEarliestAlarmMs != null) {
      alarmScheduler.scheduleExact(nextEarliestAlarmMs)
    }

    for (targeted in actions) {
      val key = targeted.personKey
      val name = targeted.personName
      when (val action = targeted.action) {
        is EngineAction.ScheduleExactAlarm,
        is EngineAction.CancelAlarm -> Unit
        is EngineAction.ShowCountdownNotification ->
          notificationHelper.showCountdown(
            contactName = action.contactName,
            triggerAtMs = action.triggerAtMs,
            reason = action.reason,
            source = action.source,
            personKey = key,
          )
        is EngineAction.ShowNudgeNotification ->
          notificationHelper.showNudge(
            contactName = action.contactName,
            reason = action.reason,
            elapsedMinutes = action.elapsedMinutes,
            nudgeNumber = action.nudgeNumber,
            silentOnly = action.silentOnly,
            source = action.source,
            personKey = key,
          )
        is EngineAction.StartAlarmAlert -> {
          if (action.downgradeToSilent) {
            notificationHelper.showNudge(
              contactName = action.contactName,
              reason = action.reason,
              elapsedMinutes = action.elapsedMinutes,
              nudgeNumber = action.cycleNumber,
              silentOnly = true,
              source = action.source,
              personKey = key,
            )
          } else {
            val intent =
              Intent(context, AlarmAlertService::class.java).apply {
                putExtra(AlarmAlertService.EXTRA_CONTACT_NAME, action.contactName)
                putExtra(AlarmAlertService.EXTRA_REASON, action.reason.name)
                putExtra(AlarmAlertService.EXTRA_ELAPSED_MINUTES, action.elapsedMinutes)
                putExtra(AlarmAlertService.EXTRA_SOURCE, action.source.name)
              }
            ContextCompat.startForegroundService(context, intent)
            notificationHelper.notifyWatchAlert(
              contactName = action.contactName,
              reason = action.reason,
              elapsedMinutes = action.elapsedMinutes,
              source = action.source,
              personKey = key,
            )
          }
        }
        is EngineAction.StopAlarmAudio -> {
          context.stopService(Intent(context, AlarmAlertService::class.java))
        }
        is EngineAction.CancelAllNotifications -> notificationHelper.cancelForPerson(key)
        is EngineAction.LogEvent ->
          repository.appendEvent(
            personKey = key,
            personName = name,
            reason = action.reason,
            outcome = action.outcome,
            source = action.source,
            responseTimeSeconds = action.responseTimeSeconds,
            metSla = action.metSla,
            nowMs = nowMs,
          )
      }
    }
  }
}
