package com.replyguard.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderStateMachineTest {

  private val defaultSettings = GuardSettings(watchedNames = listOf("Ashima"), timeoutMinutes = 2, repeatIntervalMinutes = 2)

  @Test
  fun contactMatcher_exactAndPartialAndGroup() {
    assertNotNull(ContactMatcher.matchesWatchedContact("Ashima", listOf("Ashima"), partialMatch = false))
    assertNotNull(ContactMatcher.matchesWatchedContact(" ashima ", listOf("Ashima"), partialMatch = false))
    assertNull(ContactMatcher.matchesWatchedContact("Ashima ❤️", listOf("Ashima"), partialMatch = false))
    assertNotNull(ContactMatcher.matchesWatchedContact("Ashima ❤️", listOf("Ashima"), partialMatch = true))
    assertNull(ContactMatcher.matchesWatchedContact("Checking for new messages", listOf("Checking"), partialMatch = true))

    assertTrue(ContactMatcher.looksLikeGroupSubtitle("You, Ashima, Mom"))
    assertTrue(ContactMatcher.looksLikeGroupSubtitle("3 participants"))
    assertFalse(ContactMatcher.looksLikeGroupSubtitle("online"))
    assertFalse(ContactMatcher.looksLikeGroupSubtitle("last seen today at 7:15 PM"))
  }

  @Test
  fun quietHours_handlesMidnightWrap() {
    val settings = GuardSettings(quietHoursEnabled = true, quietStartMinutes = 23 * 60, quietEndMinutes = 7 * 60)
    assertTrue(QuietHoursCalculator.isMinuteInWindow(23 * 60 + 30, settings.quietStartMinutes, settings.quietEndMinutes))
    assertTrue(QuietHoursCalculator.isMinuteInWindow(2 * 60, settings.quietStartMinutes, settings.quietEndMinutes))
    assertFalse(QuietHoursCalculator.isMinuteInWindow(14 * 60, settings.quietStartMinutes, settings.quietEndMinutes))
  }

  @Test
  fun firstMessageStarts2MinMaxCountdown_secondMessageDoesNotResetTimer() {
    val t0 = 1_000_000L
    val overLimitSettings = defaultSettings.copy(timeoutMinutes = 10)
    val r1 = ReminderStateMachine.reduce(ReminderState(), overLimitSettings, EngineEvent.IncomingNotification("Ashima"), t0)
    assertEquals(ReminderStatus.COUNTDOWN, r1.newState.status)
    assertEquals(t0 + 2 * 60_000L, r1.newState.nextFireAtMs)
    assertEquals(1, r1.newState.unrepliedMessageCount)

    val t1 = t0 + 45_000L
    val r2 = ReminderStateMachine.reduce(r1.newState, overLimitSettings, EngineEvent.IncomingNotification("Ashima"), t1)
    assertEquals(ReminderStatus.COUNTDOWN, r2.newState.status)
    assertEquals(t0 + 2 * 60_000L, r2.newState.nextFireAtMs)
    assertEquals(2, r2.newState.unrepliedMessageCount)
  }

  @Test
  fun escalation_nudgesThenAlarm_andCapsAtMaxCycles() {
    val t0 = 1_000_000L
    val nudgeSettings = defaultSettings.copy(nudgesBeforeAlarm = 2)
    var state = ReminderStateMachine.reduce(ReminderState(), nudgeSettings, EngineEvent.IncomingNotification("Ashima"), t0).newState

    // 1st fire at 2m -> Nudge #1
    var res = ReminderStateMachine.reduce(state, nudgeSettings, EngineEvent.AlarmFired, t0 + 2 * 60_000L)
    state = res.newState
    assertEquals(ReminderStatus.NUDGING, state.status)
    assertEquals(1, state.nudgeCount)
    assertTrue(res.actions.any { it is EngineAction.ShowNudgeNotification && !it.silentOnly })

    // 2nd fire at 4m -> Nudge #2
    res = ReminderStateMachine.reduce(state, nudgeSettings, EngineEvent.AlarmFired, t0 + 4 * 60_000L)
    state = res.newState
    assertEquals(ReminderStatus.NUDGING, state.status)
    assertEquals(2, state.nudgeCount)

    // 3rd fire at 6m -> Alarm #1
    res = ReminderStateMachine.reduce(state, nudgeSettings, EngineEvent.AlarmFired, t0 + 6 * 60_000L)
    state = res.newState
    assertEquals(ReminderStatus.ALARMING, state.status)
    assertEquals(1, state.alarmCycleCount)
    assertTrue(res.actions.any { it is EngineAction.StartAlarmAlert && !it.downgradeToSilent })

    // Cycles 2..5 stay ALARMING, cycle 6 auto-caps back to IDLE with silent notification
    for (cycle in 2..ReminderStateMachine.MAX_ALARM_CYCLES) {
      state = ReminderStateMachine.reduce(state, nudgeSettings, EngineEvent.AlarmFired, t0 + (6 + cycle * 2) * 60_000L).newState
      assertEquals(ReminderStatus.ALARMING, state.status)
      assertEquals(cycle, state.alarmCycleCount)
    }
    val capped = ReminderStateMachine.reduce(state, nudgeSettings, EngineEvent.AlarmFired, t0 + 20 * 60_000L)
    assertEquals(ReminderStatus.IDLE, capped.newState.status)
    assertTrue(capped.actions.any { it is EngineAction.ShowNudgeNotification && it.silentOnly })
  }

  @Test
  fun slaTracking_marksMetWithin2Min_andMissedAfter2Min() {
    val t0 = 1_000_000L
    val s1 = ReminderStateMachine.reduce(ReminderState(), defaultSettings, EngineEvent.IncomingNotification("Ashima"), t0).newState
    val fastReply = ReminderStateMachine.reduce(s1, defaultSettings, EngineEvent.OutgoingReplyDetected(), t0 + 90_000L)
    val logMet = fastReply.actions.filterIsInstance<EngineAction.LogEvent>().single()
    assertEquals(90L, logMet.responseTimeSeconds)
    assertEquals(true, logMet.metSla)

    val s2 = ReminderStateMachine.reduce(ReminderState(), defaultSettings, EngineEvent.IncomingNotification("Ashima"), t0).newState
    val lateReply = ReminderStateMachine.reduce(s2, defaultSettings, EngineEvent.OutgoingReplyDetected(), t0 + 180_000L)
    val logMissed = lateReply.actions.filterIsInstance<EngineAction.LogEvent>().single()
    assertEquals(180L, logMissed.responseTimeSeconds)
    assertEquals(false, logMissed.metSla)
  }

  @Test
  fun multiPersonCoordinator_tracksEachPersonIndependently() {
    val multiSettings = defaultSettings.copy(watchedNames = listOf("Ashima", "Mom"))
    val t0 = 1_000_000L

    // Ashima texts at t0
    val r1 = MultiPersonCoordinator.reduce(
      states = emptyMap(),
      settings = multiSettings,
      event = EngineEvent.IncomingNotification("Ashima"),
      personKey = "ashima",
      nowMs = t0,
    )
    assertEquals(t0 + 120_000L, r1.nextEarliestAlarmMs)

    // Mom texts 30s later
    val r2 = MultiPersonCoordinator.reduce(
      states = r1.newStates,
      settings = multiSettings,
      event = EngineEvent.IncomingNotification("Mom"),
      personKey = "mom",
      nowMs = t0 + 30_000L,
    )
    assertEquals(2, r2.newStates.size)
    // Earliest alarm is still Ashima's
    assertEquals(t0 + 120_000L, r2.nextEarliestAlarmMs)

    // Reply to Ashima at t0 + 90s -> only Ashima clears, Mom's timer remains active
    val r3 = MultiPersonCoordinator.reduce(
      states = r2.newStates,
      settings = multiSettings,
      event = EngineEvent.OutgoingReplyDetected(),
      personKey = "ashima",
      nowMs = t0 + 90_000L,
    )
    assertEquals(ReminderStatus.IDLE, r3.newStates["ashima"]?.status)
    assertEquals(ReminderStatus.COUNTDOWN, r3.newStates["mom"]?.status)
    assertEquals(t0 + 150_000L, r3.nextEarliestAlarmMs)
  }

  @Test
  fun activeChatLockSafetyNet_schedulesCheckIn_andClearsOnReopenWithOutgoing() {
    val t0 = 1_000_000L
    val entered = ReminderStateMachine.reduce(
      ReminderState(),
      defaultSettings,
      EngineEvent.EnteredTargetChat("Ashima", BubbleDirection.OUTGOING),
      t0,
    ).newState
    assertTrue(entered.inTargetChat)

    val left = ReminderStateMachine.reduce(
      entered,
      defaultSettings,
      EngineEvent.LeftTargetChat(BubbleDirection.OUTGOING, viaLockOrMinimize = true),
      t0 + 5_000L,
    ).newState
    assertEquals(ReminderStatus.COUNTDOWN, left.status)
    assertEquals(TriggerReason.CONVERSATION_CHECK, left.triggerReason)

    // Reopening and seeing outgoing bubble auto-clears CONVERSATION_CHECK
    val reopened = ReminderStateMachine.reduce(
      left,
      defaultSettings,
      EngineEvent.EnteredTargetChat("Ashima", BubbleDirection.OUTGOING),
      t0 + 30_000L,
    ).newState
    assertEquals(ReminderStatus.IDLE, reopened.status)

    // Locking/minimizing again sets a fresh safety-net check-in so last-second messages aren't missed
    val leftAgain = ReminderStateMachine.reduce(
      reopened,
      defaultSettings,
      EngineEvent.LeftTargetChat(BubbleDirection.OUTGOING, viaLockOrMinimize = true),
      t0 + 40_000L,
    ).newState
    assertEquals(ReminderStatus.COUNTDOWN, leftAgain.status)
    assertEquals(TriggerReason.CONVERSATION_CHECK, leftAgain.triggerReason)
  }

  @Test
  fun outgoingReply_cancelsActiveAlarm() {
    val t0 = 1_000_000L
    val counting = ReminderStateMachine.reduce(
      ReminderState(),
      defaultSettings,
      EngineEvent.IncomingNotification("Ashima"),
      t0,
    ).newState
    val replied = ReminderStateMachine.reduce(counting, defaultSettings, EngineEvent.OutgoingReplyDetected(), t0 + 90_000L)
    assertEquals(ReminderStatus.IDLE, replied.newState.status)
    assertTrue(replied.actions.any { it is EngineAction.CancelAlarm })
    assertTrue(replied.actions.any { it is EngineAction.CancelAllNotifications })
  }

  @Test
  fun smsIncomingAndOutgoingReply_tracksSourceAndCancelsOnlyMatchingSource() {
    val t0 = 1_000_000L
    val smsStarted = ReminderStateMachine.reduce(
      ReminderState(),
      defaultSettings,
      EngineEvent.IncomingNotification("Ashima", MessageSource.SMS),
      t0,
    ).newState
    assertEquals(ReminderStatus.COUNTDOWN, smsStarted.status)
    assertEquals(MessageSource.SMS, smsStarted.source)

    // WhatsApp reply does not clear an active SMS reminder
    val waReplied = ReminderStateMachine.reduce(
      smsStarted,
      defaultSettings,
      EngineEvent.OutgoingReplyDetected(MessageSource.WHATSAPP),
      t0 + 30_000L,
    ).newState
    assertEquals(ReminderStatus.COUNTDOWN, waReplied.status)

    // SMS reply clears it
    val smsReplied = ReminderStateMachine.reduce(
      waReplied,
      defaultSettings,
      EngineEvent.OutgoingReplyDetected(MessageSource.SMS),
      t0 + 60_000L,
    )
    assertEquals(ReminderStatus.IDLE, smsReplied.newState.status)
    assertTrue(smsReplied.actions.any { it is EngineAction.CancelAlarm })

    // When smsEnabled = false, incoming SMS is ignored
    val disabledSettings = defaultSettings.copy(smsEnabled = false)
    val ignored = ReminderStateMachine.reduce(
      ReminderState(),
      disabledSettings,
      EngineEvent.IncomingNotification("Ashima", MessageSource.SMS),
      t0,
    ).newState
    assertEquals(ReminderStatus.IDLE, ignored.status)
  }

  @Test
  fun activeCallOrQuietHours_downgradesAlarmToSilent() {
    val t0 = 1_000_000L
    val immediateSettings = defaultSettings.copy(nudgesBeforeAlarm = 0)
    val counting = ReminderStateMachine.reduce(
      ReminderState(),
      immediateSettings,
      EngineEvent.IncomingNotification("Ashima"),
      t0,
    ).newState
    val fired = ReminderStateMachine.reduce(
      counting,
      immediateSettings,
      EngineEvent.AlarmFired,
      t0 + 5 * 60_000L,
      isQuietHours = false,
      isInCall = true,
    )
    assertEquals(ReminderStatus.ALARMING, fired.newState.status)
    assertTrue(fired.actions.any { it is EngineAction.StartAlarmAlert && it.downgradeToSilent })
  }
}
