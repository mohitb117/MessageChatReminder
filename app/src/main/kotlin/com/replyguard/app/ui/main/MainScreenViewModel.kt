package com.replyguard.app.ui.main

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.data.db.PersonSlaSummary
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.domain.GuardEvent
import com.replyguard.app.domain.GuardSettings
import com.replyguard.app.domain.ReminderState
import com.replyguard.app.engine.PermissionHealth
import com.replyguard.app.engine.PermissionHealthChecker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

class MainScreenViewModel(application: Application) : AndroidViewModel(application) {

  private val app = application as ReplyGuardApp

  val settings: StateFlow<GuardSettings> = app.repository.settings
  val state: StateFlow<ReminderState> = app.repository.state
  val personStates: StateFlow<Map<String, ReminderState>> = app.repository.personStates
  val events: StateFlow<List<GuardEvent>> = app.repository.events
  val perPersonSla: StateFlow<List<PersonSlaSummary>> = app.repository.perPersonSla

  private val _health =
    MutableStateFlow(PermissionHealthChecker.checkAll(app, app.alarmScheduler))
  val health: StateFlow<PermissionHealth> = _health.asStateFlow()

  fun refreshHealth() {
    _health.value = PermissionHealthChecker.checkAll(app, app.alarmScheduler)
  }

  fun markDone(personKey: String? = null) {
    app.reminderEngine.dispatch(EngineEvent.ManualDone, personKey)
  }

  fun snooze1m(personKey: String? = null) {
    app.reminderEngine.dispatch(EngineEvent.Snooze(1), personKey)
  }

  fun computeSlaStats(events: List<GuardEvent>) = app.repository.computeSlaStats(events)

  fun startTestAlert() {
    app.reminderEngine.dispatch(EngineEvent.StartTestAlert)
  }

  fun pauseForHours(hours: Int) {
    val until = System.currentTimeMillis() + hours * 3_600_000L
    app.repository.updateSettings { it.copy(pauseUntilMs = until) }
    app.reminderEngine.dispatch(EngineEvent.PauseEnabled(until))
  }

  fun pauseUntilTomorrow() {
    val cal =
      Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 8)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
      }
    val until = cal.timeInMillis
    app.repository.updateSettings { it.copy(pauseUntilMs = until) }
    app.reminderEngine.dispatch(EngineEvent.PauseEnabled(until))
  }

  fun resumeGuard() {
    app.repository.updateSettings { it.copy(pauseUntilMs = null) }
    app.reminderEngine.dispatch(EngineEvent.PauseEnabled(null))
  }

  fun clearEvents() {
    app.repository.clearEvents()
  }
}
