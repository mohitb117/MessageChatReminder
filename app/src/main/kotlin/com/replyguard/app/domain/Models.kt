package com.replyguard.app.domain

import kotlinx.serialization.Serializable

@Serializable
enum class ReminderStatus {
  IDLE,
  COUNTDOWN,
  NUDGING,
  ALARMING,
  SNOOZED,
}

@Serializable
enum class TriggerReason {
  UNREPLIED_INCOMING,
  CONVERSATION_CHECK,
}

@Serializable
enum class BubbleDirection {
  INCOMING,
  OUTGOING,
  UNKNOWN,
}

@Serializable
enum class MessageSource {
  WHATSAPP,
  SMS,
}

@Serializable
enum class AccessibilityFallbackMode {
  REQUIRE_MANUAL_DONE,
  CLEAR_ON_WHATSAPP_CLEAR,
}

@Serializable
data class GuardSettings(
  val watchedNames: List<String> = listOf("Ashima"),
  val partialMatch: Boolean = false,
  val watchGroupChats: Boolean = true,
  val timeoutMinutes: Int = 2,
  val activeChatSafetyNet: Boolean = true,
  val repeatIntervalMinutes: Int = 1,
  val nudgesBeforeAlarm: Int = 0,
  val forceAlarmStream: Boolean = true,
  val alarmRingtoneUri: String? = null,
  val quietHoursEnabled: Boolean = false,
  val quietStartMinutes: Int = 23 * 60,
  val quietEndMinutes: Int = 7 * 60,
  val accessibilityFallbackMode: AccessibilityFallbackMode =
    AccessibilityFallbackMode.REQUIRE_MANUAL_DONE,
  val smsEnabled: Boolean = true,
  val pauseUntilMs: Long? = null,
)

@Serializable
data class ReminderState(
  val status: ReminderStatus = ReminderStatus.IDLE,
  val triggerReason: TriggerReason = TriggerReason.UNREPLIED_INCOMING,
  val source: MessageSource = MessageSource.WHATSAPP,
  val matchedContact: String = "Ashima",
  val firstTriggerAtMs: Long = 0L,
  val nextFireAtMs: Long = 0L,
  val nudgeCount: Int = 0,
  val alarmCycleCount: Int = 0,
  val unrepliedMessageCount: Int = 0,
  val lastClearedOutgoingAtMs: Long = 0L,
  val inTargetChat: Boolean = false,
  val suppressedUntilMs: Long = 0L,
  val isTestMode: Boolean = false,
)

@Serializable
data class GuardEvent(
  val id: Long,
  val timestampMs: Long,
  val triggerReason: TriggerReason,
  val outcome: String,
  val source: MessageSource = MessageSource.WHATSAPP,
  val personKey: String = "ashima",
  val responseTimeSeconds: Long? = null,
  val metSla: Boolean? = null,
)

data class SlaStats(
  val totalTracked: Int,
  val metCount: Int,
  val slaPercent: Int,
  val avgResponseSeconds: Long,
  val currentStreak: Int,
)
