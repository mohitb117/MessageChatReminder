# ReplyGuard — WhatsApp Reply Reminder Design

**Date:** 2026-12-01
**Target Platform:** Native Android (Kotlin, Jetpack Compose, Material 3)
**Project Location:** `/Users/mohitb117/.gemini/antigravity/scratch/reply-guard`
**Min SDK / Target SDK:** API 26 (Android 8.0) / API 36 (Android 16)

---

## 1. Intent & Why

Ensure the user never misses replying to their wife (**Ashima**) on WhatsApp within **5 minutes**.

Two specific real-world failure modes happen today:
1. **Missed notifications:** Ashima sends a WhatsApp message and the user misses the notification (phone face down, busy, or swiped away intending to reply).
2. **Suppressed notifications / unclosed conversations:** The user was just talking to Ashima in WhatsApp and locked the screen or minimized WhatsApp right before/around a follow-up message. Because WhatsApp was in the foreground seconds earlier, WhatsApp suppresses its own notification—or the user left the conversation without clearly replying or wrapping it up.

When 5 minutes pass without a reply (or without closing the loop after leaving an active chat with Ashima), the app must reliably get the user's attention with a **repeating nudge** that escalates into an **alarm-style alert**.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
- Detect incoming direct WhatsApp messages from **Ashima** (editable contact name + aliases) in the background with near-zero idle battery impact.
- Catch both missed WhatsApp notifications **and** active-chat lock/minimize scenarios (leaving her chat with her message last, or locking/minimizing directly out of an active chat with Ashima).
- Start the 5-minute countdown on the **first** unreplied message (do not reset the clock when she sends multiple consecutive messages).
- Auto-cancel the reminder when the user actually sends a reply in Ashima's chat (when Screen Guard is enabled) or taps **I Replied / Done**.
- Deliver an unmistakable **repeating nudge + alarm-style alert** (loud alarm audio + full-screen alert UI + quick actions) even in Doze mode.
- Remain 100% on-device and private: zero network permissions, zero message text stored.

### Non-Goals
- Supporting other messaging apps (SMS, Telegram, Signal, Instagram, etc.).
- Monitoring group chats Ashima participates in (direct messages only).
- Automatically sending WhatsApp messages on the user's behalf.
- Cloud sync, accounts, analytics, or Google Play Store distribution requirements.

### Anti-Goals (Failure even if it technically works)
- **Alarming while actively chatting:** Never fire a nudge or alarm while Ashima's chat is open in the foreground on screen.
- **Unstoppable runaway alarm:** If the phone is left unattended in another room, the alarm sound must not ring endlessly for hours (auto-pause ring after 60s and repeat on the configured cadence).
- **False-clear on swipe/glance:** Swiping away WhatsApp's notification or briefly opening her chat without replying must *not* cancel the reminder.
- **Battery drain / OEM kill:** No polling loops; purely event-driven listeners + exact `AlarmManager`.
- **Privacy leak:** Never store, log, or transmit message body text; never declare `android.permission.INTERNET`.

---

## 3. Constraints

- **WhatsApp sandbox isolation:** On unrooted Android, no app can read WhatsApp's private message database (`msgstore.db`) or hook WhatsApp's outgoing send API directly.
- **Notification suppression while screen is locked:** If a message silently arrives *after* the screen is already locked and WhatsApp emits zero system notification, no unrooted on-device app can read inside a locked screen until the screen wakes. The active-chat lock/minimize safety net (Trigger C below) mitigates this exact scenario by scheduling a 5-minute check-in whenever the user locks/minimizes directly from Ashima's chat.
- **Android 13+ Restricted Settings:** Sideloading an APK via file manager restricts Notification Access and Accessibility Service until the user taps "Allow restricted settings" in App Info. Installing via `adb` / Android Studio / `android run` bypasses this friction, and onboarding will document the fallback step clearly.
- **Android 14–16 Foreground Service & Full-Screen Intent rules:** Full-screen alarm intents require `USE_FULL_SCREEN_INTENT` (checked at runtime via `NotificationManager.canUseFullScreenIntent()`, with a settings shortcut if not granted). Alarm playback uses a foreground service with `foregroundServiceType="mediaPlayback"` and `AudioAttributes.USAGE_ALARM`.
- **WhatsApp variants:** Support both WhatsApp (`com.whatsapp`) and WhatsApp Business (`com.whatsapp.w4b`).

---

## 4. Approaches Considered

### Approach 1: Notification Watcher Only (`NotificationListenerService` + `AlarmManager`)
Listen solely to incoming WhatsApp notifications and trigger exact alarms after 5 minutes.
- *Trade-off:* Minimal permissions and immune to WhatsApp UI changes, but completely blind when WhatsApp suppresses its own notification (just locked/minimized) and cannot distinguish opening a chat to read from actually sending a reply.

### Approach 2: Notification Watcher + WhatsApp Screen Guard (`NotificationListenerService` + Scoped `AccessibilityService`) — **Chosen**
Combine `NotificationListenerService` + exact `AlarmManager` with an optional, WhatsApp-scoped `AccessibilityService` that tracks when Ashima's chat is active, whether the last message bubble is incoming or outgoing, unread badges on Ashima's row, and screen-lock/minimize exits from her chat. Gracefully degrades to Approach 1 if Accessibility is disabled.
- *Why chosen:* Directly solves both failure modes 100% on-device (no server, no unofficial WhatsApp linking/ToS risk), knows when the user was talking to Ashima right before locking/minimizing, and auto-cancels when an outgoing reply is actually sent.

### Approach 3: WhatsApp Linked-Device Bridge + Android App
Run an external companion server using an unofficial WhatsApp Web client (`whatsmeow`/`baileys`) linked to the user's WhatsApp account to observe all incoming/outgoing events and push alerts to the phone.
- *Trade-off:* Eliminates all OS visibility limits, but requires always-on external infrastructure, carries unofficial-protocol/ToS risk, and routes conversation metadata off-device. Rejected as unnecessarily heavy and risky.

---

## 5. Functional Behavior & Architecture

### 5.1 Contact Matching Rules (Decision: User specified "Ashima"; details below are builder/author proposals)
- Default watched contact name: `"Ashima"` (editable list of display names/aliases in Settings, e.g., `"Ashima"`, `"Ashima ❤️"`).
- Matching is case-insensitive, whitespace-trimmed exact match against the WhatsApp direct chat title (with an optional "Partial / Contains match" toggle, OFF by default to prevent false matches).
- **Direct chats only:**
  - In `NotificationListenerService`: inspect `NotificationCompat.MessagingStyle` (`!isGroupConversation`) and `EXTRA_CONVERSATION_TITLE == null`; skip `FLAG_GROUP_SUMMARY`, `FLAG_ONGOING_EVENT`, and system status notifications (e.g., "Checking for new messages", "Backing up messages").
  - In `AccessibilityService`: inspect the WhatsApp conversation toolbar title and subtitle; ignore if subtitle lists multiple participants (comma-separated names or "You, ...") indicating a group chat.

### 5.2 Three Triggers & Cancellation Rules

All triggers feed a single persisted **Reminder State Machine** (`ReminderEngine`):

1. **Trigger A — Incoming Notification (`ReplyNotificationListenerService`)**
   - On `onNotificationPosted` for a direct WhatsApp message from a watched contact:
     - If currently in `IDLE`: transition to `COUNTDOWN` (`triggerReason = UNREPLIED_INCOMING`, `firstTriggerAt = now`, alarm at `now + timeoutMinutes`).
     - If already in `COUNTDOWN`, `SNOOZED`, `NUDGING`, or `ALARMING`: **do NOT reset the timer**; increment `unrepliedMessageCount` and upgrade `triggerReason` to `UNREPLIED_INCOMING` if it was `CONVERSATION_CHECK`.
   - On `onNotificationRemoved`:
     - Swiping away (`REASON_CANCEL`) **never** cancels the timer.
     - WhatsApp clearing the notification (`REASON_APP_CANCEL` / `REASON_APP_CANCEL_ALL`):
       - When Screen Guard (`AccessibilityService`) is **enabled**: do **not** auto-cancel here; let Screen Guard confirm whether a reply is actually sent in Ashima's chat.
       - When Screen Guard is **disabled** (fallback mode): controlled by a setting — default is **Require explicit "I Replied" tap** (safer against reading and forgetting), with an optional setting to **Clear when WhatsApp clears notification**.

2. **Trigger B — WhatsApp Screen Guard (`WhatsAppAccessibilityService`)**
   - Scoped via `accessibility_service_config.xml` exclusively to `com.whatsapp` and `com.whatsapp.w4b`.
   - Tracks in-memory session state:
     - `isInTargetChat: Boolean` (true while the open WhatsApp conversation header matches a watched contact and is a direct chat).
     - `lastTargetChatSeenAt: Long` (updated continuously while in Ashima's chat).
     - `lastObservedBubbleDirection: INCOMING | OUTGOING | UNKNOWN` (inspected from the bottom-most visible message item in the chat list using a two-tier strategy: known WhatsApp resource IDs first—e.g. `status` icon / `message_text` container—falling back to horizontal layout alignment heuristics relative to screen width, where outgoing bubbles are right-aligned with delivery ticks and incoming bubbles are left-aligned without delivery ticks).
   - **While inside Ashima's chat (`isInTargetChat == true`):**
     - Suppress any active alarm/nudge audio immediately (anti-goal: never alarm while chatting with her).
     - If a newly sent **outgoing** message is detected (either send button click when input is non-empty, or the bottom-most bubble transitions to `OUTGOING` with a newer timestamp/node): cancel any active `UNREPLIED_INCOMING` or `CONVERSATION_CHECK` timer → `IDLE` (log event: `Replied in WhatsApp`).
   - **On WhatsApp main chat list:**
     - If Ashima's chat row displays a non-zero unread badge (`conversations_row_message_count` or content description indicating unread messages) and state is `IDLE` → start `COUNTDOWN` (`UNREPLIED_INCOMING`).
   - **On leaving Ashima's chat** (switching to another chat, pressing Home/Recents, switching apps, or receiving `ACTION_SCREEN_OFF`):
     - If `lastObservedBubbleDirection == INCOMING` → start (or keep) `COUNTDOWN` (`UNREPLIED_INCOMING`, 5 min from original first unreplied time or now).
     - Else if the user **locked the screen (`ACTION_SCREEN_OFF`) or minimized/left WhatsApp** directly from Ashima's chat (within 10 seconds of `isInTargetChat == true`) AND the **Active-Chat Safety Net** setting is ON (default: ON):
       - Start `COUNTDOWN` with `triggerReason = CONVERSATION_CHECK` (5 min from now).
       - This directly covers: (a) Ashima sending a message in the seconds right around screen-lock/minimize when WhatsApp suppresses its notification, and (b) making sure the user properly wrapped up / folded the conversation.
   - **Re-opening Ashima's chat during `CONVERSATION_CHECK`:**
     - If the user reopens Ashima's chat and `lastObservedBubbleDirection == OUTGOING` (confirming no silent follow-up arrived) and stays ≥ 2 seconds, auto-clear `CONVERSATION_CHECK` → `IDLE` (and if they lock/minimize again immediately, a short cooldown of e.g. 2 minutes prevents re-triggering an infinite check-in loop on the same outgoing message).

3. **Screen State Monitoring (`ScreenStateReceiver`)**
   - Dynamically registered inside `WhatsAppAccessibilityService` (and/or `ReplyNotificationListenerService`) for `Intent.ACTION_SCREEN_OFF` and `Intent.ACTION_USER_PRESENT` so locking the screen while Ashima's chat is open is detected immediately and reliably on Android 8–16.

### 5.3 Reminder State Machine & Alert Escalation

```
IDLE ──(Trigger A/B/C)──▶ COUNTDOWN (5 min)
                              │
                   [Exact Alarm fires at T+5m]
                              ▼
                          NUDGING (High-priority notification + sound/vibration)
                              │   repeats every 2 min (Nudge #1 at 5m, Nudge #2 at 7m)
                              │
                   [After N ignored nudges (default 2, or 0 for immediate alarm)]
                              ▼
                          ALARMING (Full-screen AlarmActivity + AlarmAlertService
                                    playing USAGE_ALARM audio for up to 60s,
                                    then re-ringing every repeat interval)

From COUNTDOWN / NUDGING / ALARMING:
  - "I Replied / Done" OR Outgoing reply detected in Ashima's chat ──▶ IDLE
  - "Snooze 5 min" ──▶ SNOOZED (reschedules exact alarm for now + 5 min, resumes NUDGING/ALARMING)
  - Entering Ashima's chat ──▶ silences active alarm immediately (waits for reply or exit)
  - Global Pause enabled ──▶ cancels active alarm and suppresses new triggers until unpaused
```

#### Notification & Alarm Details (Author calls — configurable in Settings)
- **Ongoing Status Notification during `COUNTDOWN`** (low-priority, silent, dismissible):
  - Title: `"Waiting for reply to Ashima"` (or `"Check-in set for Ashima"`).
  - Shows countdown target time + quick `"I Replied / All Good"` action so the user can dismiss early if they already wrapped up verbally or on another device.
- **Repeating Nudge (`NUDGING`):**
  - High-importance notification channel (`IMPORTANCE_HIGH`, heads-up banner, custom vibration pattern, notification sound).
  - Copy distinguishes trigger reason:
    - `UNREPLIED_INCOMING`: `"Ashima is waiting for your reply (X min)"`
    - `CONVERSATION_CHECK`: `"Check Ashima's chat — make sure you didn't miss a follow-up or leave it hanging"`
  - Actions: **Open WhatsApp**, **I Replied / Done**, **Snooze 5m**.
- **Alarm-Style Alert (`ALARMING`):**
  - High-importance alarm channel + `USE_FULL_SCREEN_INTENT` launching `AlarmActivity` (`setShowWhenLocked(true)`, `setTurnScreenOn(true)`).
  - `AlarmAlertService` (`foregroundServiceType="mediaPlayback"`) plays selected alarm ringtone on `AudioAttributes.USAGE_ALARM` (optional setting: respect ringer vs force alarm stream; default: force alarm stream so it breaks through vibrate/silent) + strong repeating vibration.
  - Auto-stops audio after **60 seconds** to avoid endless battery drain, leaving the high-priority alert notification visible and re-ringing on the next repeat interval until acknowledged.
  - Settings include a direct link to the Android Notification Channel's **"Override Do Not Disturb"** switch so the user can enable DND bypass cleanly through Android's standard permission model.

### 5.4 Reliability & Persistence
- **Exact Alarms:** Scheduled via `AlarmManager.setAlarmClock()` (immune to Doze mode and App Standby throttling on Android).
- **State Persistence:** Persisted via Jetpack DataStore (Preferences or Proto) so active countdowns, escalation counts, pause-until timestamps, and settings survive process death and device reboot.
- **Reboot Recovery:** `BootCompletedReceiver` (`RECEIVE_BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`) restores any active `COUNTDOWN`, `SNOOZED`, or `NUDGING` alarm on startup (firing immediately if its scheduled time already passed while powered off).
- **Event Log:** Local Room database (or bounded JSON ring buffer of last 50 events) recording timestamp, trigger type, and resolution outcome (e.g., `Replied in 1m 42s`, `Dismissed at 5m`, `Snoozed`). Strictly no message body text.

### 5.5 Screens & UX (Jetpack Compose + Material 3)
1. **Dashboard (Home Screen)**
   - **Guard Status Hero Card:** Active / Paused / Setup Needed, watched contact name (`Ashima`), and if a timer is active, a live countdown/elapsed timer with **Open WhatsApp** and **I Replied / Done** buttons.
   - **Quick Pause Row:** Pause for `1 hr`, `3 hrs`, `Until tomorrow`, or `Resume` (useful when you're physically with Ashima).
   - **Setup & Permissions Health Card:** Live status indicators with 1-tap buttons to grant:
     - Notification Access (Required)
     - WhatsApp Screen Guard / Accessibility (Recommended)
     - Post Notifications (Android 13+)
     - Full-Screen Alarm Intent (Android 14+)
     - Exact Alarms (if restricted)
     - Unrestricted Battery (Recommended)
   - **Test Alert Button:** Starts a 5-second test countdown → fires Nudge → escalates to Alarm so the user can verify sound, vibration, and lockscreen alarm immediately.
   - **Recent Activity List:** Last 20 guarded sessions (time, trigger reason, how it resolved).
2. **Settings Screen**
   - Watched Contact Names / Aliases (default: `Ashima`) + Exact vs Contains match toggle.
   - Reply Timeout (default: `5 min`, range 1–30 min).
   - Active-Chat Lock/Minimize Safety Net toggle (default: `ON`, with clear explanation).
   - Repeat Nudge Interval (default: `2 min`, options: 1 / 2 / 3 / 5 min).
   - Alarm Escalation: `After 2 nudges (default)` vs `After 1 nudge` vs `Immediately at timeout`.
   - Alarm Sound picker + Ring even when on silent/vibrate toggle + shortcut to Android DND override for the alarm channel.
   - Quiet Hours (default: `OFF`; optional start/end time window).
   - Accessibility-OFF Fallback behavior (`Require "I Replied" tap` [default] vs `Clear when WhatsApp clears notification`).
3. **Full-Screen Alarm Screen (`AlarmActivity`)**
   - Clean, high-contrast full-screen screen over lock screen showing Ashima's name, elapsed time, reason ("Unreplied message" vs "Active chat check-in"), and large thumb-friendly buttons: **Open WhatsApp**, **I Replied / All Good**, **Snooze 5 min**.

---

## 6. Decisions Made vs. Left to the Builder

### Decided with the User
- Native Android background app watching WhatsApp messages from **Ashima**.
- **5-minute** default reply window starting on the first unreplied message.
- Direct chats only (ignore group chats).
- **Repeating nudge + alarm-style alert** behavior.
- **Approach 2** (NotificationListenerService + WhatsApp-scoped AccessibilityService) including the active-chat lock/minimize safety net so the user doesn't miss silent follow-ups or leave a conversation with Ashima unclosed.

### Author Proposals (Confirmable by User)
- App name `ReplyGuard`, Kotlin + Jetpack Compose + Material 3, `minSdk 26` / `targetSdk 36`.
- Escalation default: Nudge at 5m, repeat nudge at 7m, full alarm at 9m (with 1-tap toggle for immediate alarm at 5m).
- Auto-pause alarm audio after 60s and repeat on interval so an unattended phone doesn't ring endlessly.
- Active-chat safety net includes a 2-minute anti-loop cooldown after re-checking her chat with no new incoming messages.
- Local-only architecture with zero `INTERNET` permission and no message content stored.
- 5-second "Test Alert" button on the Home screen for instant end-to-end verification.

### Left to the Builder
- Exact Gradle dependency versions, Hilt/manual DI wiring, package layout, and unit test structure.
- Exact Material 3 color palette, typography, and Compose component breakdown.
- Specific WhatsApp view-id fallbacks and unit-testable pure Kotlin abstractions for the Accessibility node tree parser and Reminder state machine.
- Deep-link intent strategy for "Open WhatsApp" (launch WhatsApp main or direct chat intent via contact/package launch fallback).
