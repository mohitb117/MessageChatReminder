# RFC-0001: MessageChatReminder Architecture & Per-Person Reply SLA Guard

- **Status:** Implemented (`main`)
- **Date:** 2026-12-01
- **Target Platform:** Android (API 26–36, Kotlin, Jetpack Compose, Room)

---

## 1. Problem Statement

Important messages from family or close contacts are easy to miss in three real-world scenarios:
1. **Missed notifications:** The phone is face-down, on silent/vibrate, or notifications are swiped away without replying.
2. **Last-second in-chat lock/minimize:** The user is actively inside a WhatsApp chat, locks the screen or minimizes the app right as a follow-up arrives, and WhatsApp suppresses its own system notification because the chat was just in the foreground.
3. **Group chat & multi-person overload:** Messages arrive across multiple people and group chats simultaneously, making it easy to lose track of who is still waiting for a reply.

Additionally, smartwatches often silence or drop foreground-service notifications (`FLAG_ONGOING_EVENT`) and updated notification IDs (`setOnlyAlertOnce`), causing wrist alerts to fail silently.

## 2. Goals & Non-Goals

### Goals
- Enforce a strict **1–2 minute max reply SLA** per watched person or group.
- Support **WhatsApp**, **WhatsApp Business**, and **SMS** (direct and group chats).
- Track each comma-separated watched name as an **independent person** with isolated timers and per-person SLA miss history in **Room**.
- Deliver unmistakable **repeating nudges + `USAGE_ALARM` audio + smartwatch buzz/ring** alerts, even in Doze mode or on Vibrate/Silent.
- Operate **100% on-device** with zero `INTERNET` permission and zero message-body storage.

### Non-Goals
- Cloud sync, external linked-device WhatsApp bridges, or auto-sending replies.
- Unrooted inspection of WhatsApp's encrypted `msgstore.db`.

## 3. System Design

### 3.1 Multi-Person State Machine (`MultiPersonCoordinator` + `ReminderStateMachine`)
- State is maintained per normalized `personKey` (`Map<String, ReminderState>`) and persisted atomically in `SharedPreferences` via `kotlinx.serialization`.
- **States:** `IDLE` → `COUNTDOWN` → (`NUDGING` if `nudgesBeforeAlarm > 0`) → `ALARMING` ↔ `SNOOZED` → `IDLE`.
- **Defaults:** `timeoutMinutes = 2` (clamped `1..2`), `repeatIntervalMinutes = 1` (clamped `1..2`), `nudgesBeforeAlarm = 0` (immediate alarm at SLA expiry), `MAX_ALARM_CYCLES = 5` (auto-caps unattended ringing to a silent persistent notification).
- `AlarmScheduler` computes the **earliest `nextFireAtMs`** across all active person states and schedules a single exact `AlarmManager.setAlarmClock()`. On `AlarmFired`, all due persons are reduced and the next earliest deadline is scheduled.

### 3.2 Dual-Channel Watchers
1. **`ReplyNotificationListenerService`** (`com.whatsapp`, `com.whatsapp.w4b`, Google/Samsung/stock SMS):
   - Extracts `MessagingStyle` sender names and `conversationTitle` so group chats match either by group name or by any watched sender inside the group.
   - Ignores `REASON_CANCEL` (user swipe-away never clears a timer).
2. **`WhatsAppAccessibilityService`** (scoped to WhatsApp packages, `notificationTimeout = 50ms`):
   - Detects `EnteredTargetChat`, `OutgoingReplyDetected` (send button tap or bottom-most bubble transitioning to outgoing with delivery ticks/right-alignment), `UnreadRowDetected`, and `LeftTargetChat`.
   - Registers `ACTION_SCREEN_OFF` (takes a fresh bubble reading and schedules `CONVERSATION_CHECK` when leaving/locking a watched chat) and `ACTION_USER_PRESENT` (re-scans WhatsApp immediately on unlock for silent messages).
3. **`SmsReceiver` & `SmsSentObserver`**:
   - Catches `Telephony.Sms.Intents.SMS_RECEIVED_ACTION` even when the SMS app is open and resolves sender numbers via `ContactsContract.PhoneLookup`.
   - Observes `Telephony.Sms.Sent.CONTENT_URI` to auto-clear SMS timers when a reply is sent.

### 3.3 Phone + Smartwatch Alert Delivery (`NotificationHelper` + `AlarmAlertService`)
- `AlarmAlertService` (`foregroundServiceType="mediaPlayback"`) plays `USAGE_ALARM` audio with `PowerManager.PARTIAL_WAKE_LOCK` (auto-stopping after 60s per cycle) and launches `AlarmActivity` via `USE_FULL_SCREEN_INTENT`.
- Because Android marks foreground-service notifications as `FLAG_ONGOING_EVENT` (which Wear OS / Galaxy Watch companion apps filter out), `NotificationHelper` posts a **separate non-ongoing, bridgeable watch alert** (`NOTIF_ID_WATCH_ALERT + personOffset`, `setLocalOnly(false)`, `setOnlyAlertOnce(false)`, non-null `USAGE_ALARM` channel sound + vibration pattern).
- `showNudge` cancels the silent countdown ID and posts under a separate `NOTIF_ID_NUDGE + personOffset` so One UI / Wear OS treats it as a fresh alert rather than a silent update.

### 3.4 Per-Person SLA Persistence (Room)
- `ReplyGuardDatabase` (`reply_guard.db`, currently `version = 2`) stores `SlaEventEntity` rows (`personKey`, `timestampMs`, `triggerReason`, `source`, `outcome`, `responseTimeSeconds`, `metSla`).
- `SlaEventDao` exposes `observeRecentEvents(200)` and `observePerPersonSlaSummary()` (`GROUP BY personKey` calculating `totalTracked`, `metCount`, `missedCount`, and `avgResponseSeconds`).
- **Migration Policy (Strict):** Never use `.fallbackToDestructiveMigration()` on `ReplyGuardDatabase`. Every schema bump **must** provide an explicit, non-destructive `Migration(from, to)` (e.g., `MIGRATION_1_2`) so user SLA history is never lost.

## 4. Known Android OS Constraints
- If the device is **already locked** from outside WhatsApp and WhatsApp suppresses its notification, no unrooted on-device app can read WhatsApp's private database while locked; the `ACTION_USER_PRESENT` re-scan catches it immediately upon unlock.
- During active calls (`AudioManager.mode` in `MODE_IN_CALL` / `MODE_IN_COMMUNICATION` / `MODE_RINGTONE`) or optional Quiet Hours, loud `USAGE_ALARM` audio is downgraded to a silent visual notification.

## 5. Testing & Verification
- Pure Kotlin domain logic (`ContactMatcher`, `QuietHoursCalculator`, `ReminderStateMachine`, `MultiPersonCoordinator`) is covered by JUnit unit tests in `ReminderStateMachineTest.kt`.
- End-to-end device verification uses the Dashboard's **Test 5s Alert** flow plus live WhatsApp/SMS lock-screen scenarios.
