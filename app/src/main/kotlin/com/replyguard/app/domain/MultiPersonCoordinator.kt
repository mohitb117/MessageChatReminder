package com.replyguard.app.domain

data class TargetedAction(
  val personKey: String,
  val personName: String,
  val action: EngineAction,
)

data class MultiTransitionResult(
  val newStates: Map<String, ReminderState>,
  val actions: List<TargetedAction>,
  val nextEarliestAlarmMs: Long?,
  val shouldCancelAlarm: Boolean,
)

object MultiPersonCoordinator {

  fun reduce(
    states: Map<String, ReminderState>,
    settings: GuardSettings,
    event: EngineEvent,
    personKey: String? = null,
    nowMs: Long,
    isQuietHours: Boolean = false,
    isInCall: Boolean = false,
  ): MultiTransitionResult {
    val updated = states.toMutableMap()
    val collected = mutableListOf<TargetedAction>()

    val targetKeys: List<String> =
      when (event) {
        is EngineEvent.IncomingNotification ->
          listOf(personKey ?: event.contactName.trim().lowercase())
        is EngineEvent.UnreadRowDetected ->
          listOf(personKey ?: event.contactName.trim().lowercase())
        is EngineEvent.EnteredTargetChat ->
          listOf(personKey ?: event.contactName.trim().lowercase())
        is EngineEvent.LeftTargetChat ->
          if (personKey != null) listOf(personKey)
          else updated.filterValues { it.inTargetChat }.keys.toList()
        is EngineEvent.OutgoingReplyDetected ->
          if (personKey != null) listOf(personKey)
          else updated.filterValues { it.status != ReminderStatus.IDLE && it.source == event.source }.keys.toList()
        is EngineEvent.AlarmFired ->
          updated.filterValues { it.status != ReminderStatus.IDLE && it.nextFireAtMs <= nowMs + 1_000L }.keys.toList()
        is EngineEvent.ManualDone,
        is EngineEvent.Snooze,
        is EngineEvent.OpenWhatsAppTapped ->
          if (personKey != null) listOf(personKey)
          else updated.filterValues { it.status != ReminderStatus.IDLE }.keys.toList()
        is EngineEvent.PauseEnabled,
        is EngineEvent.DeviceBooted,
        is EngineEvent.WhatsAppNotificationCleared ->
          updated.keys.toList()
        is EngineEvent.StartTestAlert -> {
          val first = settings.watchedNames.firstOrNull { it.isNotBlank() }?.trim() ?: "Ashima"
          listOf(personKey ?: first.lowercase())
        }
      }

    for (key in targetKeys) {
      val current = updated[key] ?: ReminderState(matchedContact = key)
      val res =
        ReminderStateMachine.reduce(
          state = current,
          settings = settings,
          event = event,
          nowMs = nowMs,
          isQuietHours = isQuietHours,
          isInCall = isInCall,
        )
      updated[key] = res.newState
      val displayName =
        res.newState.matchedContact.takeIf { it.isNotBlank() }
          ?: current.matchedContact.takeIf { it.isNotBlank() }
          ?: key
      for (action in res.actions) {
        if (action !is EngineAction.ScheduleExactAlarm && action !is EngineAction.CancelAlarm) {
          collected += TargetedAction(personKey = key, personName = displayName, action = action)
        }
      }
    }

    val earliestAlarm =
      updated.values
        .filter { it.status != ReminderStatus.IDLE && it.nextFireAtMs > 0L }
        .minOfOrNull { it.nextFireAtMs }

    val anyActive = updated.values.any { it.status != ReminderStatus.IDLE }

    return MultiTransitionResult(
      newStates = updated,
      actions = collected,
      nextEarliestAlarmMs = earliestAlarm,
      shouldCancelAlarm = !anyActive,
    )
  }
}
