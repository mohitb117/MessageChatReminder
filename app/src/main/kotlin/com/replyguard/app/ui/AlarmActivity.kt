package com.replyguard.app.ui

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.domain.MessageSource
import com.replyguard.app.domain.ReminderStatus
import com.replyguard.app.domain.TriggerReason
import com.replyguard.app.engine.PermissionHealthChecker
import com.replyguard.app.engine.WhatsAppLauncher
import com.replyguard.app.ui.theme.ReplyGuardTheme
import kotlinx.coroutines.delay

class AlarmActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    configureLockScreenWake()
    enableEdgeToEdge()

    val app = applicationContext as ReplyGuardApp

    setContent {
      ReplyGuardTheme {
        val state by app.repository.state.collectAsState()
        LaunchedEffect(state.status) {
          if (state.status == ReminderStatus.IDLE) {
            finish()
          }
        }

        AlarmScreen(
          contactName = state.matchedContact,
          reason = state.triggerReason,
          source = state.source,
          firstTriggerAtMs = state.firstTriggerAtMs,
          onOpenWhatsApp = {
            val accEnabled = PermissionHealthChecker.isAccessibilityServiceEnabled(this)
            app.reminderEngine.dispatch(EngineEvent.OpenWhatsAppTapped(accEnabled))
            WhatsAppLauncher.openChatApp(this, state.source)
            finish()
          },
          onMarkDone = {
            app.reminderEngine.dispatch(EngineEvent.ManualDone)
            finish()
          },
          onSnooze = {
            app.reminderEngine.dispatch(EngineEvent.Snooze(1))
            finish()
          },
        )
      }
    }
  }

  private fun configureLockScreenWake() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
      val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
      km.requestDismissKeyguard(this, null)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
          WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
          WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
      )
    }
  }
}

@Composable
private fun AlarmScreen(
  contactName: String,
  reason: TriggerReason,
  source: MessageSource,
  firstTriggerAtMs: Long,
  onOpenWhatsApp: () -> Unit,
  onMarkDone: () -> Unit,
  onSnooze: () -> Unit,
) {
  var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      nowMs = System.currentTimeMillis()
      delay(1_000L)
    }
  }

  val elapsedSec = ((nowMs - firstTriggerAtMs).coerceAtLeast(0L)) / 1000L
  val mins = elapsedSec / 60
  val secs = elapsedSec % 60
  val elapsedText = String.format("%d:%02d", mins, secs)
  val appLabel = if (source == MessageSource.SMS) "SMS" else "WhatsApp"
  val openLabel = if (source == MessageSource.SMS) "Open Messages" else "Open WhatsApp"

  val headline =
    when (reason) {
      TriggerReason.UNREPLIED_INCOMING -> "Reply to $contactName"
      TriggerReason.CONVERSATION_CHECK -> "Check $contactName's chat"
    }
  val subtitle =
    when (reason) {
      TriggerReason.UNREPLIED_INCOMING ->
        "You haven't responded to $contactName on $appLabel yet."
      TriggerReason.CONVERSATION_CHECK ->
        "You recently locked or left WhatsApp while talking to $contactName — make sure you didn't miss a follow-up or leave it hanging."
    }

  Column(
    modifier =
      Modifier.fillMaxSize()
        .background(Color(0xFF1A0B0E))
        .safeDrawingPadding()
        .padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Spacer(Modifier.height(16.dp))

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Icon(
        imageVector = Icons.Rounded.NotificationsActive,
        contentDescription = null,
        tint = Color(0xFFFF6B6B),
        modifier = Modifier.size(72.dp),
      )
      Spacer(Modifier.height(20.dp))
      Text(
        text = headline,
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(12.dp))
      Text(
        text = "Waiting $elapsedText",
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.ExtraBold,
        color = Color(0xFFFF8A80),
      )
      Spacer(Modifier.height(16.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyLarge,
        color = Color(0xFFE0D4D6),
        textAlign = TextAlign.Center,
      )
    }

    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Button(
        onClick = onOpenWhatsApp,
        modifier = Modifier.fillMaxWidth().height(60.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366), contentColor = Color.Black),
      ) {
        Text(openLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      }

      Button(
        onClick = onMarkDone,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155), contentColor = Color.White),
      ) {
        Text("I Replied / All Good", style = MaterialTheme.typography.titleMedium)
      }

      OutlinedButton(
        onClick = onSnooze,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(16.dp),
      ) {
        Text("Snooze 1 minute", color = Color(0xFFCBD5E1))
      }
    }
  }
}
