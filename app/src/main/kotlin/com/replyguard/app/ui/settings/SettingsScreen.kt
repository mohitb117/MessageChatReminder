package com.replyguard.app.ui.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.AccessibilityFallbackMode
import com.replyguard.app.engine.NotificationHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as ReplyGuardApp
  val settings by app.repository.settings.collectAsState()

  var namesText by remember(settings.watchedNames) {
    mutableStateOf(settings.watchedNames.joinToString(", "))
  }

  val ringtoneLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      if (result.resultCode == Activity.RESULT_OK) {
        val uri: Uri? =
          if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
          } else {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
          }
        app.repository.updateSettings { it.copy(alarmRingtoneUri = uri?.toString()) }
      }
    }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Guard Settings", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
          }
        },
      )
    }
  ) { innerPadding ->
    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(innerPadding)
          .verticalScroll(rememberScrollState())
          .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text("Watched People & Groups", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      OutlinedTextField(
        value = namesText,
        onValueChange = { raw ->
          namesText = raw
          val parsed = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
          if (parsed.isNotEmpty()) {
            app.repository.updateSettings { it.copy(watchedNames = parsed) }
          }
        },
        label = { Text("Comma-separated names (e.g. Ashima, Mom, Family)") },
        supportingText = { Text("Each name gets its own independent timer and per-person SLA miss tracking.") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
      )

      ToggleRow(
        title = "Partial / Contains Match",
        subtitle = "Off = exact name match (safer). On = matches if contact name contains the text.",
        checked = settings.partialMatch,
        onCheckedChange = { checked -> app.repository.updateSettings { it.copy(partialMatch = checked) } },
      )

      ToggleRow(
        title = "Watch Group Chats",
        subtitle = "Remind when any watched person texts in a group chat, or when a watched group name receives a message.",
        checked = settings.watchGroupChats,
        onCheckedChange = { checked -> app.repository.updateSettings { it.copy(watchGroupChats = checked) } },
      )

      ToggleRow(
        title = "Watch SMS / Text Messages",
        subtitle = "Also watch incoming & outgoing SMS on top of WhatsApp.",
        checked = settings.smsEnabled,
        onCheckedChange = { checked -> app.repository.updateSettings { it.copy(smsEnabled = checked) } },
      )

      HorizontalDivider()

      Text("Timing & Escalation (2m Max SLA)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      Text("Reply SLA timeout (max 2 min)", fontWeight = FontWeight.Medium)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1 to "1 min", 2 to "2 min (Max)").forEach { (mins, label) ->
          FilterChip(
            selected = settings.timeoutMinutes == mins,
            onClick = { app.repository.updateSettings { it.copy(timeoutMinutes = mins) } },
            label = { Text(label) },
          )
        }
      }

      Text("Repeat alert every (max 2 min)", fontWeight = FontWeight.Medium)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1, 2).forEach { mins ->
          FilterChip(
            selected = settings.repeatIntervalMinutes == mins,
            onClick = { app.repository.updateSettings { it.copy(repeatIntervalMinutes = mins) } },
            label = { Text("${mins}m") },
          )
        }
      }

      Text("Escalate to full-screen alarm", fontWeight = FontWeight.Medium)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0 to "Immediate", 1 to "After 1 nudge", 2 to "After 2 nudges").forEach { (count, label) ->
          FilterChip(
            selected = settings.nudgesBeforeAlarm == count,
            onClick = { app.repository.updateSettings { it.copy(nudgesBeforeAlarm = count) } },
            label = { Text(label) },
          )
        }
      }

      ToggleRow(
        title = "Active-Chat Lock/Minimize Safety Net",
        subtitle = "Schedules a 5m check-in if you lock your phone or leave WhatsApp right out of Ashima's chat.",
        checked = settings.activeChatSafetyNet,
        onCheckedChange = { checked ->
          app.repository.updateSettings { it.copy(activeChatSafetyNet = checked) }
        },
      )

      HorizontalDivider()

      Text("Alarm & Sound", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      ToggleRow(
        title = "Ring on Alarm stream (breaks Silent/Vibrate)",
        subtitle = "Uses Android's Alarm audio channel so you hear it even if ringer is muted.",
        checked = settings.forceAlarmStream,
        onCheckedChange = { checked ->
          app.repository.updateSettings { it.copy(forceAlarmStream = checked) }
        },
      )

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
          onClick = {
            val intent =
              Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                settings.alarmRingtoneUri?.let {
                  putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it))
                }
              }
            ringtoneLauncher.launch(intent)
          }
        ) {
          Text("Choose Alarm Sound")
        }
        OutlinedButton(
          onClick = {
            val intent =
              Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, NotificationHelper.CHANNEL_ALARM)
              }
            context.startActivity(intent)
          }
        ) {
          Text("DND Override")
        }
      }

      HorizontalDivider()

      Text("Quiet Hours & Fallback", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      ToggleRow(
        title = "Quiet Hours (11:00 PM – 7:00 AM)",
        subtitle = "Suppresses loud alarm audio during sleep while keeping silent visual nudges.",
        checked = settings.quietHoursEnabled,
        onCheckedChange = { checked ->
          app.repository.updateSettings { it.copy(quietHoursEnabled = checked) }
        },
      )

      ToggleRow(
        title = "If Screen Guard is OFF, clear when WhatsApp clears notification",
        subtitle = "Off (Recommended) = requires tapping 'I Replied' so reading & forgetting still reminds you.",
        checked =
          settings.accessibilityFallbackMode == AccessibilityFallbackMode.CLEAR_ON_WHATSAPP_CLEAR,
        onCheckedChange = { checked ->
          app.repository.updateSettings {
            it.copy(
              accessibilityFallbackMode =
                if (checked) AccessibilityFallbackMode.CLEAR_ON_WHATSAPP_CLEAR
                else AccessibilityFallbackMode.REQUIRE_MANUAL_DONE
            )
          }
        },
      )

      Spacer(Modifier.height(24.dp))
    }
  }
}

@Composable
private fun ToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}
