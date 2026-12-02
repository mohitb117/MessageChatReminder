package com.replyguard.app.data

import android.content.Context
import android.content.SharedPreferences
import com.replyguard.app.data.db.PersonSlaSummary
import com.replyguard.app.data.db.ReplyGuardDatabase
import com.replyguard.app.data.db.SlaEventEntity
import com.replyguard.app.domain.GuardEvent
import com.replyguard.app.domain.GuardSettings
import com.replyguard.app.domain.MessageSource
import com.replyguard.app.domain.ReminderState
import com.replyguard.app.domain.ReminderStatus
import com.replyguard.app.domain.SlaStats
import com.replyguard.app.domain.TriggerReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class GuardRepository(context: Context) {

  private val prefs: SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private val db = ReplyGuardDatabase.getInstance(context)
  private val dao = db.slaEventDao()
  private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  private val lock = Any()

  private val _settings = MutableStateFlow(loadSettings())
  val settings: StateFlow<GuardSettings> = _settings.asStateFlow()

  private val _personStates = MutableStateFlow(loadPersonStates())
  val personStates: StateFlow<Map<String, ReminderState>> = _personStates.asStateFlow()

  // Primary active state for backward compatibility with single-state observers (e.g. AlarmActivity)
  val state: StateFlow<ReminderState> =
    _personStates
      .map { map -> selectPrimaryState(map) }
      .stateIn(ioScope, SharingStarted.Eagerly, selectPrimaryState(_personStates.value))

  val events: StateFlow<List<GuardEvent>> =
    dao
      .observeRecentEvents(MAX_EVENTS)
      .map { list ->
        list.map { entity ->
          GuardEvent(
            id = entity.id,
            timestampMs = entity.timestampMs,
            triggerReason =
              runCatching { TriggerReason.valueOf(entity.triggerReason) }
                .getOrDefault(TriggerReason.UNREPLIED_INCOMING),
            outcome = "[${entity.personName}] ${entity.outcome}",
            source =
              runCatching { MessageSource.valueOf(entity.source) }
                .getOrDefault(MessageSource.WHATSAPP),
            personKey = entity.personKey,
            responseTimeSeconds = entity.responseTimeSeconds,
            metSla = entity.metSla,
          )
        }
      }
      .stateIn(ioScope, SharingStarted.Eagerly, emptyList())

  val perPersonSla: StateFlow<List<PersonSlaSummary>> =
    dao
      .observePerPersonSlaSummary()
      .stateIn(ioScope, SharingStarted.Eagerly, emptyList())

  fun updateSettings(transform: (GuardSettings) -> GuardSettings): GuardSettings {
    synchronized(lock) {
      val updated = transform(_settings.value)
      prefs.edit().putString(KEY_SETTINGS, json.encodeToString(updated)).apply()
      _settings.value = updated
      return updated
    }
  }

  fun savePersonStates(newStates: Map<String, ReminderState>) {
    synchronized(lock) {
      val cleaned = newStates.filterValues { it.status != ReminderStatus.IDLE || it.inTargetChat || it.lastClearedOutgoingAtMs > 0L }
      prefs.edit().putString(KEY_PERSON_STATES, json.encodeToString(cleaned)).apply()
      _personStates.value = cleaned
    }
  }

  fun appendEvent(
    personKey: String,
    personName: String,
    reason: TriggerReason,
    outcome: String,
    source: MessageSource = MessageSource.WHATSAPP,
    responseTimeSeconds: Long? = null,
    metSla: Boolean? = null,
    nowMs: Long = System.currentTimeMillis(),
  ) {
    ioScope.launch {
      dao.insert(
        SlaEventEntity(
          personKey = personKey.trim().lowercase(),
          personName = personName.trim().ifBlank { personKey },
          timestampMs = nowMs,
          triggerReason = reason.name,
          source = source.name,
          outcome = outcome,
          responseTimeSeconds = responseTimeSeconds,
          metSla = metSla,
        )
      )
    }
  }

  fun clearEvents() {
    ioScope.launch { dao.clearAll() }
  }

  fun computeSlaStats(events: List<GuardEvent>): SlaStats {
    val tracked = events.filter { it.metSla != null && it.responseTimeSeconds != null }
    if (tracked.isEmpty()) {
      return SlaStats(
        totalTracked = 0,
        metCount = 0,
        slaPercent = 100,
        avgResponseSeconds = 0L,
        currentStreak = 0,
      )
    }
    val metCount = tracked.count { it.metSla == true }
    val avgSec = tracked.mapNotNull { it.responseTimeSeconds }.average().toLong()
    var streak = 0
    for (event in tracked) {
      if (event.metSla == true) streak++ else break
    }
    return SlaStats(
      totalTracked = tracked.size,
      metCount = metCount,
      slaPercent = ((metCount * 100.0) / tracked.size).toInt(),
      avgResponseSeconds = avgSec,
      currentStreak = streak,
    )
  }

  private fun selectPrimaryState(map: Map<String, ReminderState>): ReminderState {
    val active = map.values.filter { it.status != ReminderStatus.IDLE }
    if (active.isEmpty()) return ReminderState()
    return active.maxWithOrNull(
      compareBy<ReminderState> { it.status == ReminderStatus.ALARMING }
        .thenBy { it.status == ReminderStatus.NUDGING }
        .thenByDescending { it.nextFireAtMs }
    ) ?: ReminderState()
  }

  private fun loadSettings(): GuardSettings {
    val raw = prefs.getString(KEY_SETTINGS, null) ?: return GuardSettings()
    val loaded = runCatching { json.decodeFromString<GuardSettings>(raw) }.getOrDefault(GuardSettings())
    return loaded.copy(
      timeoutMinutes = loaded.timeoutMinutes.coerceIn(1, 2),
      repeatIntervalMinutes = loaded.repeatIntervalMinutes.coerceIn(1, 2),
    )
  }

  private fun loadPersonStates(): Map<String, ReminderState> {
    val raw = prefs.getString(KEY_PERSON_STATES, null) ?: return emptyMap()
    return runCatching { json.decodeFromString<Map<String, ReminderState>>(raw) }.getOrDefault(emptyMap())
  }

  companion object {
    private const val PREFS_NAME = "reply_guard_prefs"
    private const val KEY_SETTINGS = "guard_settings"
    private const val KEY_PERSON_STATES = "person_reminder_states"
    private const val MAX_EVENTS = 200
  }
}
