package com.replyguard.app.ui.main

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.data.db.PersonSlaSummary
import com.replyguard.app.domain.GuardEvent
import com.replyguard.app.domain.MessageSource
import com.replyguard.app.domain.ReminderState
import com.replyguard.app.domain.ReminderStatus
import com.replyguard.app.domain.SlaStats
import com.replyguard.app.domain.TriggerReason
import com.replyguard.app.engine.PermissionHealth
import com.replyguard.app.engine.WhatsAppLauncher
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
  onOpenSettings: () -> Unit,
  viewModel: MainScreenViewModel = viewModel(),
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val settings by viewModel.settings.collectAsState()
  val state by viewModel.state.collectAsState()
  val personStates by viewModel.personStates.collectAsState()
  val events by viewModel.events.collectAsState()
  val perPersonSla by viewModel.perPersonSla.collectAsState()
  val health by viewModel.health.collectAsState()

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      viewModel.refreshHealth()
    }

  val smsPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      (context.applicationContext as? ReplyGuardApp)?.ensureSmsObserverRegistered()
      viewModel.refreshHealth()
    }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshHealth()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
  var selectedPersonKey by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(state.status, settings.pauseUntilMs) {
    while (true) {
      nowMs = System.currentTimeMillis()
      delay(1_000L)
    }
  }

  val isPaused = settings.pauseUntilMs != null && settings.pauseUntilMs!! > nowMs
  val coreReady = health.notificationListenerEnabled && health.postNotificationsGranted

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("MessageChatReminder", fontWeight = FontWeight.Bold) },
        actions = {
          IconButton(onClick = onOpenSettings) {
            Icon(Icons.Rounded.Settings, contentDescription = "Settings")
          }
        },
      )
    }
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      item {
        HeroStatusCard(
          watchedNames = settings.watchedNames,
          timeoutMinutes = settings.timeoutMinutes,
          smsEnabled = settings.smsEnabled,
          stateStatus = state.status,
          stateSource = state.source,
          triggerReason = state.triggerReason,
          nextFireAtMs = state.nextFireAtMs,
          firstTriggerAtMs = state.firstTriggerAtMs,
          nowMs = nowMs,
          isPaused = isPaused,
          pauseUntilMs = settings.pauseUntilMs,
          coreReady = coreReady,
          onOpenChatApp = { WhatsAppLauncher.openChatApp(context, state.source) },
          onMarkDone = { viewModel.markDone() },
          onSnooze = { viewModel.snooze1m() },
          onResume = viewModel::resumeGuard,
        )
      }

      val activePersons = personStates.entries.filter { it.value.status != ReminderStatus.IDLE }
      if (activePersons.size > 1) {
        item {
          ActivePersonsCard(
            activePersons = activePersons,
            nowMs = nowMs,
            onOpen = { src -> WhatsAppLauncher.openChatApp(context, src) },
            onDone = { key -> viewModel.markDone(key) },
            onSnooze = { key -> viewModel.snooze1m(key) },
          )
        }
      }

      item {
        val slaStats = remember(events) { viewModel.computeSlaStats(events) }
        SlaScorecardCard(
          stats = slaStats,
          perPersonSla = perPersonSla,
          slaTargetMinutes = settings.timeoutMinutes,
        )
      }

      item {
        Card(modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Quick Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (isPaused) {
                AssistChip(onClick = viewModel::resumeGuard, label = { Text("Resume Guard") })
              } else {
                AssistChip(onClick = { viewModel.pauseForHours(1) }, label = { Text("Pause 1h") })
                AssistChip(onClick = { viewModel.pauseForHours(3) }, label = { Text("Pause 3h") })
                AssistChip(onClick = viewModel::pauseUntilTomorrow, label = { Text("Until Tomorrow") })
              }
              AssistChip(
                onClick = viewModel::startTestAlert,
                label = { Text("Test 5s Alert") },
                leadingIcon = {
                  Icon(
                    Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                  )
                },
              )
            }
          }
        }
      }

      item {
        PermissionsHealthCard(
          health = health,
          onRequestNotificationAccess = {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
          },
          onRequestAccessibility = {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
          },
          onRequestPostNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
          },
          onRequestFullScreenIntent = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
              context.startActivity(
                Intent(
                  Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                  Uri.parse("package:${context.packageName}"),
                )
              )
            }
          },
          onRequestExactAlarm = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
              context.startActivity(
                Intent(
                  Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                  Uri.parse("package:${context.packageName}"),
                )
              )
            }
          },
          onRequestBatteryUnrestricted = {
            openBatteryOptimizationSettings(context)
          },
          onRequestSmsPermissions = {
            smsPermissionLauncher.launch(
              arrayOf(
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.READ_SMS,
                Manifest.permission.READ_CONTACTS,
              )
            )
          },
        )
      }

      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Recent Activity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
          if (events.isNotEmpty()) {
            TextButton(onClick = viewModel::clearEvents) { Text("Clear") }
          }
        }
        val filterPeople =
          (settings.watchedNames.map { it.trim().lowercase() to it.trim() } +
            perPersonSla.map { it.personKey to it.personKey.replaceFirstChar { c -> c.uppercase() } })
            .filter { it.first.isNotBlank() }
            .distinctBy { it.first }
        if (filterPeople.size > 1) {
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
              selected = selectedPersonKey == null,
              onClick = { selectedPersonKey = null },
              label = { Text("All") },
            )
            filterPeople.forEach { (key, name) ->
              FilterChip(
                selected = selectedPersonKey == key,
                onClick = { selectedPersonKey = if (selectedPersonKey == key) null else key },
                label = { Text(name) },
              )
            }
          }
        }
      }

      val filteredEvents =
        if (selectedPersonKey == null) events
        else events.filter { it.personKey == selectedPersonKey }

      if (filteredEvents.isEmpty()) {
        item {
          Text(
            "No guarded sessions yet. Send yourself a Test 5s Alert or wait for a message from ${settings.watchedNames.firstOrNull() ?: "Ashima"}.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        items(filteredEvents.take(50), key = { it.id }) { event ->
          EventRow(event)
        }
      }

      item { Spacer(Modifier.height(24.dp)) }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HeroStatusCard(
  watchedNames: List<String>,
  timeoutMinutes: Int,
  smsEnabled: Boolean,
  stateStatus: ReminderStatus,
  stateSource: MessageSource,
  triggerReason: TriggerReason,
  nextFireAtMs: Long,
  firstTriggerAtMs: Long,
  nowMs: Long,
  isPaused: Boolean,
  pauseUntilMs: Long?,
  coreReady: Boolean,
  onOpenChatApp: () -> Unit,
  onMarkDone: () -> Unit,
  onSnooze: () -> Unit,
  onResume: () -> Unit,
) {
  val contactLabel = watchedNames.joinToString(", ").ifBlank { "Ashima" }
  val channelsLabel = if (smsEnabled) "WhatsApp & SMS" else "WhatsApp"
  val openButtonLabel = if (stateSource == MessageSource.SMS) "Open Messages" else "Open WhatsApp"
  val containerColor =
    when {
      stateStatus == ReminderStatus.ALARMING || stateStatus == ReminderStatus.NUDGING ->
        MaterialTheme.colorScheme.errorContainer
      stateStatus == ReminderStatus.COUNTDOWN || stateStatus == ReminderStatus.SNOOZED ->
        MaterialTheme.colorScheme.tertiaryContainer
      isPaused -> MaterialTheme.colorScheme.surfaceVariant
      !coreReady -> MaterialTheme.colorScheme.secondaryContainer
      else -> MaterialTheme.colorScheme.primaryContainer
    }

  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = containerColor),
  ) {
    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector =
            when {
              isPaused -> Icons.Rounded.PauseCircle
              !coreReady -> Icons.Rounded.Warning
              else -> Icons.Rounded.Shield
            },
          contentDescription = null,
          modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
          text =
            when {
              stateStatus == ReminderStatus.ALARMING -> "Alarm Active — $contactLabel"
              stateStatus == ReminderStatus.NUDGING -> "Nudging — $contactLabel"
              stateStatus == ReminderStatus.COUNTDOWN -> "Countdown Active — $contactLabel"
              stateStatus == ReminderStatus.SNOOZED -> "Snoozed — $contactLabel"
              isPaused -> "Guard Paused"
              !coreReady -> "Setup Needed"
              else -> "Watching $channelsLabel for $contactLabel"
            },
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
        )
      }

      if (stateStatus != ReminderStatus.IDLE) {
        val remainingSec = ((nextFireAtMs - nowMs).coerceAtLeast(0L)) / 1000L
        val elapsedSec = ((nowMs - firstTriggerAtMs).coerceAtLeast(0L)) / 1000L
        val reasonText =
          when (triggerReason) {
            TriggerReason.UNREPLIED_INCOMING -> "Unreplied incoming message"
            TriggerReason.CONVERSATION_CHECK -> "Active-chat lock/minimize check-in"
          }
        Text(
          text = "$reasonText • Elapsed ${formatSec(elapsedSec)} • Next alert in ${formatSec(remainingSec)}",
          style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(onClick = onOpenChatApp) { Text(openButtonLabel) }
          FilledTonalButton(onClick = onMarkDone) { Text("I Replied") }
          OutlinedButton(onClick = onSnooze) { Text("Snooze 1m") }
        }
      } else if (isPaused && pauseUntilMs != null) {
        val untilText = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(pauseUntilMs))
        Text("Paused until $untilText. Tap Resume whenever you're ready.")
        Button(onClick = onResume) { Text("Resume Guard") }
      } else if (!coreReady) {
        Text("Enable Notification Access and Notification Permission below so MessageChatReminder can watch $contactLabel's messages.")
      } else {
        Text(
          "Remind after ${timeoutMinutes}m of an unreplied message or leaving an active chat without wrapping up.",
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    }
  }
}

@Composable
private fun PermissionsHealthCard(
  health: PermissionHealth,
  onRequestNotificationAccess: () -> Unit,
  onRequestAccessibility: () -> Unit,
  onRequestPostNotifications: () -> Unit,
  onRequestFullScreenIntent: () -> Unit,
  onRequestExactAlarm: () -> Unit,
  onRequestBatteryUnrestricted: () -> Unit,
  onRequestSmsPermissions: () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text("Setup & Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

      PermissionRow(
        title = "Notification Access (Required)",
        subtitle = "Sees incoming WhatsApp & SMS notifications from Ashima.",
        granted = health.notificationListenerEnabled,
        onGrant = onRequestNotificationAccess,
      )
      PermissionRow(
        title = "SMS & Contacts Access (Recommended for SMS)",
        subtitle = "Catches incoming SMS even if Messages is open & auto-clears when you reply.",
        granted = health.smsPermissionsGranted,
        onGrant = onRequestSmsPermissions,
      )
      PermissionRow(
        title = "WhatsApp Screen Guard (Recommended)",
        subtitle = "Catches lock/minimize right after chatting & auto-clears when you reply.",
        granted = health.accessibilityEnabled,
        onGrant = onRequestAccessibility,
      )
      PermissionRow(
        title = "Post Notifications",
        subtitle = "Required to show nudges and alarms.",
        granted = health.postNotificationsGranted,
        onGrant = onRequestPostNotifications,
      )
      PermissionRow(
        title = "Full-Screen Alarm Intent",
        subtitle = "Allows alarm screen to wake your lock screen.",
        granted = health.fullScreenIntentGranted,
        onGrant = onRequestFullScreenIntent,
      )
      PermissionRow(
        title = "Exact Alarms",
        subtitle = "Fires 5-minute reminders on time even in Doze mode.",
        granted = health.exactAlarmGranted,
        onGrant = onRequestExactAlarm,
      )
      PermissionRow(
        title = "Unrestricted Battery",
        subtitle = "Prevents Android from killing background watchers.",
        granted = health.batteryOptimizationIgnored,
        onGrant = onRequestBatteryUnrestricted,
      )
    }
  }
}

@Composable
private fun PermissionRow(
  title: String,
  subtitle: String,
  granted: Boolean,
  onGrant: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
      Icon(
        imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
        contentDescription = null,
        tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        modifier = Modifier.size(20.dp),
      )
      Spacer(Modifier.width(10.dp))
      Column {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    if (!granted) {
      Spacer(Modifier.width(8.dp))
      FilledTonalButton(onClick = onGrant) { Text("Enable") }
    }
  }
}

@Composable
private fun ActivePersonsCard(
  activePersons: List<Map.Entry<String, ReminderState>>,
  nowMs: Long,
  onOpen: (MessageSource) -> Unit,
  onDone: (String) -> Unit,
  onSnooze: (String) -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(
        "Active Person Timers (${activePersons.size})",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      activePersons.forEach { (key, pState) ->
        val remSec = ((pState.nextFireAtMs - nowMs).coerceAtLeast(0L)) / 1000L
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(pState.matchedContact, fontWeight = FontWeight.SemiBold)
            Text(
              "${pState.source.name} • Next in ${formatSec(remSec)}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { onOpen(pState.source) }) { Text("Open") }
            FilledTonalButton(onClick = { onDone(key) }) { Text("Done") }
            TextButton(onClick = { onSnooze(key) }) { Text("1m") }
          }
        }
      }
    }
  }
}

@Composable
private fun SlaScorecardCard(
  stats: SlaStats,
  perPersonSla: List<PersonSlaSummary>,
  slaTargetMinutes: Int,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(
        "Response SLA (≤ ${slaTargetMinutes}m)",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      if (stats.totalTracked == 0) {
        Text(
          "No replies tracked yet. Every real message session is scored per person in Room against your ${slaTargetMinutes}-minute SLA.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          SlaMetric("SLA Rate", "${stats.slaPercent}% (${stats.metCount}/${stats.totalTracked})")
          SlaMetric("Streak", "${stats.currentStreak}")
          SlaMetric("Avg Reply", formatSec(stats.avgResponseSeconds))
        }
        if (perPersonSla.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text(
            "Per-Person SLA Breakdown",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
          )
          perPersonSla.forEach { person ->
            val pct =
              if (person.totalTracked > 0) ((person.metCount * 100.0) / person.totalTracked).toInt()
              else 100
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                person.personKey.replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "$pct% • ${person.missedCount} missed • avg ${formatSec(person.avgResponseSeconds)}",
                style = MaterialTheme.typography.bodySmall,
                color =
                  if (person.missedCount > 0) MaterialTheme.colorScheme.error
                  else MaterialTheme.colorScheme.primary,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SlaMetric(label: String, value: String) {
  Column {
    Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun EventRow(event: GuardEvent) {
  val timeText = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(event.timestampMs))
  val reasonLabel =
    when (event.triggerReason) {
      TriggerReason.UNREPLIED_INCOMING -> "Incoming message"
      TriggerReason.CONVERSATION_CHECK -> "Chat check-in"
    }
  val slaTag =
    when (event.metSla) {
      true -> " • MET SLA"
      false -> " • MISSED SLA"
      null -> ""
    }
  val slaColor =
    when (event.metSla) {
      true -> MaterialTheme.colorScheme.primary
      false -> MaterialTheme.colorScheme.error
      null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
  Card(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(event.outcome, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(
          text = "$reasonLabel$slaTag",
          style = MaterialTheme.typography.bodySmall,
          color = slaColor,
        )
      }
      Text(timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

private fun formatSec(totalSec: Long): String {
  val m = totalSec / 60
  val s = totalSec % 60
  return String.format("%d:%02d", m, s)
}

private fun openBatteryOptimizationSettings(context: Context) {
  val intent =
    Intent(
      Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
      Uri.parse("package:${context.packageName}"),
    )
  runCatching { context.startActivity(intent) }.onFailure {
    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
  }
}
