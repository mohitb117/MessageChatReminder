# MessageChatReminder

A 100% on-device Android background app (zero `INTERNET` permission) that enforces a strict **2-minute max reply SLA** for incoming **WhatsApp** and **SMS** messages from your chosen people and group chats, with repeating phone alarms, smartwatch buzz/ring bridging, and per-person Room SLA tracking.

## Key Features

- **WhatsApp, WhatsApp Business & SMS:** Watches direct chats, group chats (matching either the group name or any watched sender inside the group), and incoming/outgoing SMS.
- **Individual Per-Person Tracking:** Every comma-separated name in Settings (e.g., `Ashima, Mom, Family`) gets its own independent timer, notification actions, and SLA record.
- **Strict 2-Minute Max SLA:** Configurable between `1 min` and `2 min` (no large timeouts or long snoozes) with `1m`/`2m` repeat alerts.
- **Phone + Smartwatch Alarm Alerts:**
  - Plays `USAGE_ALARM` audio (breaking through Silent/Vibrate) with `PARTIAL_WAKE_LOCK` and wakes the lockscreen (`AlarmActivity`).
  - Posts a dedicated non-ongoing, bridgeable watch alert (`NOTIF_ID_WATCH_ALERT`) so connected smartwatches (Galaxy Watch, Wear OS, etc.) buzz and chime on every alert cycle.
- **Last-Second In-Chat Lock/Minimize Safety Net:** Scoped `WhatsAppAccessibilityService` (`50ms` responsiveness) detects when you send a reply to auto-clear, re-scans on phone unlock (`ACTION_USER_PRESENT`), and schedules a 2-minute check-in if you lock/minimize directly out of a watched chat.
- **Room SLA Database:** Persists up to 200 recent sessions in `reply_guard.db` (`SlaEventEntity`, `SlaEventDao`) with a **Response SLA Scorecard**, **Per-Person SLA Breakdown**, and per-person **Recent Activity** filter chips.
- **100% Private & Offline:** Never declares `android.permission.INTERNET`; never logs or stores message body text.

## Architecture Overview

```
WhatsApp Notification / Group ─▶ ReplyNotificationListenerService ──┐
WhatsApp Chat Screen / Lock   ─▶ WhatsAppAccessibilityService       ├──▶ ReminderEngine ──▶ MultiPersonCoordinator
SMS Received / Sent           ─▶ SmsReceiver / SmsSentObserver      ┘           │
                                                                                ├──▶ AlarmScheduler (AlarmManager.setAlarmClock)
                                                                                ├──▶ NotificationHelper (Phone + Watch alerts)
                                                                                ├──▶ AlarmAlertService (USAGE_ALARM audio + wake lock)
                                                                                └──▶ GuardRepository ──▶ Room (reply_guard.db)
```

## Build & Install

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Installing via `adb` avoids Android 13+ "Restricted Settings" blocks when enabling Notification Access and Accessibility.

## Setup on Device

1. Open **MessageChatReminder** and enable **Notification Access**, **WhatsApp Screen Guard (Accessibility)**, **Post Notifications**, **Full-Screen Alarm Intent**, **Exact Alarms**, **Unrestricted Battery**, and **SMS & Contacts Access**.
2. In your watch companion app (e.g., Galaxy Wearable / Wear OS), ensure notifications are enabled for **MessageChatReminder**.
3. Tap **Test 5s Alert** on the Dashboard and lock your phone to verify sound, vibration, watch buzz, and lockscreen wake.

## Documentation

- [RFC-0001: MessageChatReminder Architecture & SLA Guard](docs/rfcs/RFC-0001-message-chat-reminder-architecture.md)
- [Initial Design Spec](docs/superpowers/specs/2026-12-01-whatsapp-reply-reminder-design.md)
