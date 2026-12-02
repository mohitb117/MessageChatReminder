package com.replyguard.app.domain

sealed interface EngineEvent {
  data class IncomingNotification(
    val contactName: String,
    val source: MessageSource = MessageSource.WHATSAPP,
  ) : EngineEvent

  data class WhatsAppNotificationCleared(val accessibilityEnabled: Boolean) : EngineEvent

  data class UnreadRowDetected(val contactName: String) : EngineEvent

  data class EnteredTargetChat(
    val contactName: String,
    val lastBubbleDirection: BubbleDirection,
  ) : EngineEvent

  data class OutgoingReplyDetected(
    val source: MessageSource = MessageSource.WHATSAPP,
  ) : EngineEvent

  data class LeftTargetChat(
    val lastBubbleDirection: BubbleDirection,
    val viaLockOrMinimize: Boolean,
  ) : EngineEvent

  data object AlarmFired : EngineEvent

  data object ManualDone : EngineEvent

  data class Snooze(val minutes: Int = 5) : EngineEvent

  data class OpenWhatsAppTapped(val accessibilityEnabled: Boolean) : EngineEvent

  data class PauseEnabled(val pauseUntilMs: Long?) : EngineEvent

  data object StartTestAlert : EngineEvent

  data object DeviceBooted : EngineEvent
}

sealed interface EngineAction {
  data class ScheduleExactAlarm(val triggerAtMs: Long) : EngineAction

  data object CancelAlarm : EngineAction

  data class ShowCountdownNotification(
    val contactName: String,
    val triggerAtMs: Long,
    val reason: TriggerReason,
    val source: MessageSource = MessageSource.WHATSAPP,
  ) : EngineAction

  data class ShowNudgeNotification(
    val contactName: String,
    val reason: TriggerReason,
    val elapsedMinutes: Int,
    val nudgeNumber: Int,
    val silentOnly: Boolean,
    val source: MessageSource = MessageSource.WHATSAPP,
  ) : EngineAction

  data class StartAlarmAlert(
    val contactName: String,
    val reason: TriggerReason,
    val elapsedMinutes: Int,
    val cycleNumber: Int,
    val downgradeToSilent: Boolean,
    val source: MessageSource = MessageSource.WHATSAPP,
  ) : EngineAction

  data object StopAlarmAudio : EngineAction

  data object CancelAllNotifications : EngineAction

  data class LogEvent(
    val reason: TriggerReason,
    val outcome: String,
    val source: MessageSource = MessageSource.WHATSAPP,
    val responseTimeSeconds: Long? = null,
    val metSla: Boolean? = null,
  ) : EngineAction
}

data class TransitionResult(
  val newState: ReminderState,
  val actions: List<EngineAction>,
)

object ReminderStateMachine {

  const val MAX_ALARM_CYCLES = 5
  const val MAX_TIMEOUT_MINUTES = 2
  const val MAX_REPEAT_MINUTES = 2
  private const val ANTI_LOOP_COOLDOWN_MS = 2 * 60_000L
  private const val EXIT_GRACE_MS = 60_000L
  private const val FALLBACK_OPEN_GRACE_MS = 90_000L
  private const val TEST_COUNTDOWN_MS = 5_000L
  private const val TEST_REPEAT_MS = 10_000L

  fun reduce(
    state: ReminderState,
    settings: GuardSettings,
    event: EngineEvent,
    nowMs: Long,
    isQuietHours: Boolean = false,
    isInCall: Boolean = false,
  ): TransitionResult {
    val isPaused = settings.pauseUntilMs != null && settings.pauseUntilMs > nowMs

    return when (event) {
      is EngineEvent.PauseEnabled -> {
        if (event.pauseUntilMs != null && event.pauseUntilMs > nowMs && state.status != ReminderStatus.IDLE) {
          TransitionResult(
            newState = ReminderState(lastClearedOutgoingAtMs = state.lastClearedOutgoingAtMs),
            actions =
              listOf(
                EngineAction.CancelAlarm,
                EngineAction.StopAlarmAudio,
                EngineAction.CancelAllNotifications,
                EngineAction.LogEvent(state.triggerReason, "Paused by user"),
              ),
          )
        } else {
          TransitionResult(state, emptyList())
        }
      }

      is EngineEvent.IncomingNotification -> {
        if (isPaused) return TransitionResult(state, emptyList())
        if (event.source == MessageSource.SMS && !settings.smsEnabled) {
          return TransitionResult(state, emptyList())
        }
        handleUnrepliedTrigger(
          state = state,
          settings = settings,
          contactName = event.contactName,
          reason = TriggerReason.UNREPLIED_INCOMING,
          source = event.source,
          nowMs = nowMs,
        )
      }

      is EngineEvent.UnreadRowDetected -> {
        if (isPaused) return TransitionResult(state, emptyList())
        if (state.status == ReminderStatus.IDLE) {
          handleUnrepliedTrigger(
            state,
            settings,
            event.contactName,
            TriggerReason.UNREPLIED_INCOMING,
            nowMs,
          )
        } else {
          TransitionResult(state, emptyList())
        }
      }

      is EngineEvent.WhatsAppNotificationCleared -> {
        if (
          !event.accessibilityEnabled &&
            settings.accessibilityFallbackMode == AccessibilityFallbackMode.CLEAR_ON_WHATSAPP_CLEAR &&
            state.status != ReminderStatus.IDLE
        ) {
          clearToIdle(state, nowMs, "WhatsApp notification cleared")
        } else {
          TransitionResult(state, emptyList())
        }
      }

      is EngineEvent.EnteredTargetChat -> {
        val updated = state.copy(inTargetChat = true, matchedContact = event.contactName)
        val actions = mutableListOf<EngineAction>()
        if (state.status == ReminderStatus.ALARMING || state.status == ReminderStatus.NUDGING) {
          actions += EngineAction.StopAlarmAudio
        }
        if (
          state.status == ReminderStatus.COUNTDOWN &&
            state.triggerReason == TriggerReason.CONVERSATION_CHECK &&
            event.lastBubbleDirection == BubbleDirection.OUTGOING
        ) {
          return TransitionResult(
            newState =
              ReminderState(
                inTargetChat = true,
                matchedContact = event.contactName,
                lastClearedOutgoingAtMs = nowMs,
              ),
            actions =
              listOf(
                EngineAction.CancelAlarm,
                EngineAction.StopAlarmAudio,
                EngineAction.CancelAllNotifications,
                EngineAction.LogEvent(TriggerReason.CONVERSATION_CHECK, "Verified closed in WhatsApp"),
              ),
          )
        }
        TransitionResult(updated, actions)
      }

      is EngineEvent.OutgoingReplyDetected -> {
        if (state.status != ReminderStatus.IDLE && event.source == state.source) {
          val elapsedSec = ((nowMs - state.firstTriggerAtMs).coerceAtLeast(0L)) / 1000L
          val label = formatDurationLabel(elapsedSec)
          val appLabel = if (event.source == MessageSource.SMS) "SMS" else "WhatsApp"
          val slaLimitSec = settings.timeoutMinutes.coerceIn(1, MAX_TIMEOUT_MINUTES) * 60L
          val metSla = if (state.isTestMode) null else elapsedSec <= slaLimitSec
          TransitionResult(
            newState = ReminderState(inTargetChat = state.inTargetChat, lastClearedOutgoingAtMs = nowMs),
            actions =
              listOf(
                EngineAction.CancelAlarm,
                EngineAction.StopAlarmAudio,
                EngineAction.CancelAllNotifications,
                EngineAction.LogEvent(
                  reason = state.triggerReason,
                  outcome = "Replied in $appLabel ($label)",
                  source = state.source,
                  responseTimeSeconds = if (state.isTestMode) null else elapsedSec,
                  metSla = metSla,
                ),
              ),
          )
        } else {
          TransitionResult(state.copy(lastClearedOutgoingAtMs = nowMs), emptyList())
        }
      }

      is EngineEvent.LeftTargetChat -> {
        val base = state.copy(inTargetChat = false)
        if (isPaused) return TransitionResult(base, emptyList())

        // If already in NUDGING/ALARMING/SNOOZED and user left without replying, give 60s grace
        if (
          base.status == ReminderStatus.NUDGING ||
            base.status == ReminderStatus.ALARMING ||
            base.status == ReminderStatus.SNOOZED
        ) {
          val nextAt = nowMs + EXIT_GRACE_MS
          return TransitionResult(
            newState = base.copy(nextFireAtMs = nextAt),
            actions = listOf(EngineAction.ScheduleExactAlarm(nextAt)),
          )
        }

        if (event.lastBubbleDirection == BubbleDirection.INCOMING) {
          return handleUnrepliedTrigger(
            base,
            settings,
            base.matchedContact,
            TriggerReason.UNREPLIED_INCOMING,
            nowMs,
          )
        }

        if (
          event.viaLockOrMinimize &&
            settings.activeChatSafetyNet &&
            base.status == ReminderStatus.IDLE
        ) {
          return handleUnrepliedTrigger(
            base,
            settings,
            base.matchedContact,
            TriggerReason.CONVERSATION_CHECK,
            nowMs,
          )
        }

        TransitionResult(base, emptyList())
      }

      is EngineEvent.AlarmFired -> {
        if (state.status == ReminderStatus.IDLE || isPaused) {
          return TransitionResult(state, listOf(EngineAction.StopAlarmAudio))
        }

        // If user is currently inside Ashima's chat, suppress firing and wait for exit/reply
        if (state.inTargetChat) {
          return TransitionResult(state, listOf(EngineAction.StopAlarmAudio))
        }

        // If in temporary grace window (e.g. Open WhatsApp tapped in fallback mode)
        if (state.suppressedUntilMs > nowMs) {
          return TransitionResult(
            newState = state.copy(nextFireAtMs = state.suppressedUntilMs),
            actions = listOf(EngineAction.ScheduleExactAlarm(state.suppressedUntilMs)),
          )
        }

        val elapsedMinutes =
          (((nowMs - state.firstTriggerAtMs).coerceAtLeast(0L)) / 60_000L).toInt().coerceAtLeast(1)
        val repeatMs =
          if (state.isTestMode) TEST_REPEAT_MS
          else settings.repeatIntervalMinutes.coerceIn(1, MAX_REPEAT_MINUTES) * 60_000L

        val shouldEscalateToAlarm =
          when (state.status) {
            ReminderStatus.COUNTDOWN, ReminderStatus.SNOOZED -> settings.nudgesBeforeAlarm <= 0
            ReminderStatus.NUDGING -> state.nudgeCount >= settings.nudgesBeforeAlarm
            ReminderStatus.ALARMING -> true
            ReminderStatus.IDLE -> false
          }

        if (!shouldEscalateToAlarm) {
          val newNudgeCount = state.nudgeCount + 1
          val nextAt = nowMs + repeatMs
          val silentOnly = isQuietHours || isInCall
          val nextState =
            state.copy(
              status = ReminderStatus.NUDGING,
              nudgeCount = newNudgeCount,
              nextFireAtMs = nextAt,
            )
          return TransitionResult(
            newState = nextState,
            actions =
              listOf(
                EngineAction.ShowNudgeNotification(
                  contactName = state.matchedContact,
                  reason = state.triggerReason,
                  elapsedMinutes = elapsedMinutes,
                  nudgeNumber = newNudgeCount,
                  silentOnly = silentOnly,
                  source = state.source,
                ),
                EngineAction.ScheduleExactAlarm(nextAt),
              ),
          )
        }

        // ALARMING path
        val newCycle = state.alarmCycleCount + 1
        if (newCycle > MAX_ALARM_CYCLES) {
          return TransitionResult(
            newState = ReminderState(lastClearedOutgoingAtMs = state.lastClearedOutgoingAtMs),
            actions =
              listOf(
                EngineAction.CancelAlarm,
                EngineAction.StopAlarmAudio,
                EngineAction.ShowNudgeNotification(
                  contactName = state.matchedContact,
                  reason = state.triggerReason,
                  elapsedMinutes = elapsedMinutes,
                  nudgeNumber = state.nudgeCount + 1,
                  silentOnly = true,
                  source = state.source,
                ),
                EngineAction.LogEvent(
                  state.triggerReason,
                  "Auto-capped after $MAX_ALARM_CYCLES alarm cycles",
                  state.source,
                  responseTimeSeconds = ((nowMs - state.firstTriggerAtMs).coerceAtLeast(0L)) / 1000L,
                  metSla = false,
                ),
              ),
          )
        }

        val nextAt = nowMs + repeatMs
        val downgradeToSilent = isQuietHours || isInCall
        val nextState =
          state.copy(
            status = ReminderStatus.ALARMING,
            alarmCycleCount = newCycle,
            nextFireAtMs = nextAt,
          )
        TransitionResult(
          newState = nextState,
          actions =
            listOf(
              EngineAction.StartAlarmAlert(
                contactName = state.matchedContact,
                reason = state.triggerReason,
                elapsedMinutes = elapsedMinutes,
                cycleNumber = newCycle,
                downgradeToSilent = downgradeToSilent,
                source = state.source,
              ),
              EngineAction.ScheduleExactAlarm(nextAt),
            ),
        )
      }

      is EngineEvent.ManualDone -> {
        if (state.status == ReminderStatus.IDLE) {
          TransitionResult(state, listOf(EngineAction.StopAlarmAudio, EngineAction.CancelAllNotifications))
        } else {
          val elapsedSec = ((nowMs - state.firstTriggerAtMs).coerceAtLeast(0L)) / 1000L
          val slaLimitSec = settings.timeoutMinutes.coerceIn(1, MAX_TIMEOUT_MINUTES) * 60L
          val outcome =
            if (state.isTestMode) "Test alert dismissed"
            else "Marked Done (${formatDurationLabel(elapsedSec)})"
          clearToIdle(
            state = state,
            nowMs = nowMs,
            outcome = outcome,
            responseTimeSeconds = if (state.isTestMode) null else elapsedSec,
            metSla = if (state.isTestMode) null else elapsedSec <= slaLimitSec,
          )
        }
      }

      is EngineEvent.Snooze -> {
        if (state.status == ReminderStatus.IDLE) return TransitionResult(state, emptyList())
        val snoozeMins = event.minutes.coerceIn(1, MAX_TIMEOUT_MINUTES)
        val nextAt = nowMs + snoozeMins * 60_000L
        TransitionResult(
          newState =
            state.copy(
              status = ReminderStatus.SNOOZED,
              nextFireAtMs = nextAt,
              alarmCycleCount = 0,
            ),
          actions =
            listOf(
              EngineAction.StopAlarmAudio,
              EngineAction.ScheduleExactAlarm(nextAt),
              EngineAction.ShowCountdownNotification(
                contactName = state.matchedContact,
                triggerAtMs = nextAt,
                reason = state.triggerReason,
                source = state.source,
              ),
              EngineAction.LogEvent(state.triggerReason, "Snoozed ${snoozeMins}m", state.source),
            ),
        )
      }

      is EngineEvent.OpenWhatsAppTapped -> {
        if (state.status == ReminderStatus.IDLE) return TransitionResult(state, emptyList())
        val actions = mutableListOf<EngineAction>(EngineAction.StopAlarmAudio)
        val newState =
          if (!event.accessibilityEnabled) {
            val graceUntil = nowMs + FALLBACK_OPEN_GRACE_MS
            actions += EngineAction.ScheduleExactAlarm(graceUntil)
            state.copy(suppressedUntilMs = graceUntil, nextFireAtMs = graceUntil)
          } else {
            state
          }
        TransitionResult(newState, actions)
      }

      is EngineEvent.StartTestAlert -> {
        val contact = settings.watchedNames.firstOrNull { it.isNotBlank() } ?: "Ashima"
        val fireAt = nowMs + TEST_COUNTDOWN_MS
        val testState =
          ReminderState(
            status = ReminderStatus.COUNTDOWN,
            triggerReason = TriggerReason.UNREPLIED_INCOMING,
            matchedContact = contact,
            firstTriggerAtMs = nowMs,
            nextFireAtMs = fireAt,
            nudgeCount = 0,
            alarmCycleCount = 0,
            unrepliedMessageCount = 1,
            isTestMode = true,
          )
        TransitionResult(
          newState = testState,
          actions =
            listOf(
              EngineAction.ScheduleExactAlarm(fireAt),
              EngineAction.ShowCountdownNotification(
                contactName = contact,
                triggerAtMs = fireAt,
                reason = TriggerReason.UNREPLIED_INCOMING,
              ),
            ),
        )
      }

      is EngineEvent.DeviceBooted -> {
        if (state.status == ReminderStatus.IDLE || isPaused) {
          TransitionResult(state, emptyList())
        } else {
          val targetMs = if (state.nextFireAtMs <= nowMs) nowMs + 2_000L else state.nextFireAtMs
          TransitionResult(
            newState = state.copy(nextFireAtMs = targetMs),
            actions =
              listOf(
                EngineAction.ScheduleExactAlarm(targetMs),
                EngineAction.ShowCountdownNotification(
                  contactName = state.matchedContact,
                  triggerAtMs = targetMs,
                  reason = state.triggerReason,
                ),
              ),
          )
        }
      }
    }
  }

  private fun handleUnrepliedTrigger(
    state: ReminderState,
    settings: GuardSettings,
    contactName: String,
    reason: TriggerReason,
    nowMs: Long,
    source: MessageSource = MessageSource.WHATSAPP,
  ): TransitionResult {
    if (state.status == ReminderStatus.IDLE) {
      val fireAt = nowMs + settings.timeoutMinutes.coerceIn(1, MAX_TIMEOUT_MINUTES) * 60_000L
      val newState =
        state.copy(
          status = ReminderStatus.COUNTDOWN,
          triggerReason = reason,
          source = source,
          matchedContact = contactName,
          firstTriggerAtMs = nowMs,
          nextFireAtMs = fireAt,
          nudgeCount = 0,
          alarmCycleCount = 0,
          unrepliedMessageCount = if (reason == TriggerReason.UNREPLIED_INCOMING) 1 else 0,
          suppressedUntilMs = 0L,
          isTestMode = false,
        )
      return TransitionResult(
        newState = newState,
        actions =
          listOf(
            EngineAction.ScheduleExactAlarm(fireAt),
            EngineAction.ShowCountdownNotification(
              contactName = contactName,
              triggerAtMs = fireAt,
              reason = reason,
              source = source,
            ),
          ),
      )
    }

    // Already active: do NOT reset the timer! Upgrade reason if needed and increment count.
    val upgradedReason =
      if (reason == TriggerReason.UNREPLIED_INCOMING) TriggerReason.UNREPLIED_INCOMING
      else state.triggerReason
    val newCount =
      if (reason == TriggerReason.UNREPLIED_INCOMING) state.unrepliedMessageCount + 1
      else state.unrepliedMessageCount

    return TransitionResult(
      newState =
        state.copy(
          triggerReason = upgradedReason,
          unrepliedMessageCount = newCount,
        ),
      actions = emptyList(),
    )
  }

  private fun clearToIdle(
    state: ReminderState,
    nowMs: Long,
    outcome: String,
    responseTimeSeconds: Long? = null,
    metSla: Boolean? = null,
  ): TransitionResult {
    return TransitionResult(
      newState =
        ReminderState(
          inTargetChat = state.inTargetChat,
          lastClearedOutgoingAtMs = nowMs,
        ),
      actions =
        listOf(
          EngineAction.CancelAlarm,
          EngineAction.StopAlarmAudio,
          EngineAction.CancelAllNotifications,
          EngineAction.LogEvent(state.triggerReason, outcome, state.source, responseTimeSeconds, metSla),
        ),
    )
  }

  private fun formatDurationLabel(seconds: Long): String {
    val mins = seconds / 60
    val remSec = seconds % 60
    return if (mins > 0) "${mins}m ${remSec}s" else "${remSec}s"
  }
}
