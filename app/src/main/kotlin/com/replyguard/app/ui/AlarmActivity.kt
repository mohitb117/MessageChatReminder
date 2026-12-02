package com.replyguard.app.ui

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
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
          contactName = state.matchedContact.ifBlank { "Watched Contact" },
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

  val pulse =
    rememberInfiniteTransition(label = "alarm_pulse").animateFloat(
      initialValue = 0.94f,
      targetValue = 1.08f,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "pulse_scale",
    )

  val elapsedSec = ((nowMs - firstTriggerAtMs).coerceAtLeast(0L)) / 1000L
  val mins = elapsedSec / 60
  val secs = elapsedSec % 60
  val elapsedText = String.format("%d:%02d", mins, secs)
  val appLabel = if (source == MessageSource.SMS) "SMS" else "WHATSAPP"
  val openLabel = if (source == MessageSource.SMS) "Open Messages" else "Open WhatsApp"

  val headline =
    when (reason) {
      TriggerReason.UNREPLIED_INCOMING -> "Reply to $contactName"
      TriggerReason.CONVERSATION_CHECK -> "Check $contactName's chat"
    }
  val subtitle =
    when (reason) {
      TriggerReason.UNREPLIED_INCOMING ->
        "$contactName is waiting for your ${if (source == MessageSource.SMS) "text" else "WhatsApp"} reply."
      TriggerReason.CONVERSATION_CHECK ->
        "You locked or left WhatsApp while talking to $contactName — make sure you didn't miss a follow-up."
    }

  BoxWithConstraints(
    modifier =
      Modifier.fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors = listOf(Color(0xFF2B0912), Color(0xFF15070C), Color(0xFF0B070A))
          )
        )
        .safeDrawingPadding()
        .padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    val isExpanded = maxWidth >= 600.dp

    Surface(
      modifier =
        Modifier.widthIn(max = if (isExpanded) 520.dp else 440.dp)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
      shape = RoundedCornerShape(28.dp),
      color = Color(0xFF1E0D13),
      border = BorderStroke(1.dp, Color(0x4DFF6B6B)),
      tonalElevation = 8.dp,
    ) {
      Column(
        modifier = Modifier.padding(horizontal = if (isExpanded) 32.dp else 22.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = Color(0x33FF5252),
          border = BorderStroke(1.dp, Color(0x66FF5252)),
        ) {
          Text(
            text = "REPLY SLA ALARM • $appLabel",
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFFFB4AB),
          )
        }

        Box(
          modifier =
            Modifier.size(88.dp)
              .scale(pulse.value)
              .background(Color(0x26FF5252), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier = Modifier.size(64.dp).background(Color(0x40FF5252), CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Rounded.NotificationsActive,
              contentDescription = null,
              tint = Color(0xFFFF8A80),
              modifier = Modifier.size(36.dp),
            )
          }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(
            text = headline,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            textAlign = TextAlign.Center,
          )
          Spacer(Modifier.height(8.dp))
          Text(
            text = elapsedText,
            style =
              MaterialTheme.typography.displayMedium.copy(
                fontFeatureSettings = "tnum"
              ),
            fontWeight = FontWeight.ExtraBold,
            color = Color(0xFFFF6B6B),
          )
          Spacer(Modifier.height(8.dp))
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFFDCD0D4),
            textAlign = TextAlign.Center,
          )
        }

        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Button(
            onClick = onOpenWhatsApp,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = Color(0xFF25D366),
                contentColor = Color(0xFF04210F),
              ),
          ) {
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(openLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Button(
              onClick = onMarkDone,
              modifier = Modifier.weight(1f).height(52.dp),
              shape = RoundedCornerShape(16.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = Color(0xFF334155),
                  contentColor = Color.White,
                ),
            ) {
              Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("I Replied", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }

            OutlinedButton(
              onClick = onSnooze,
              modifier = Modifier.weight(1f).height(52.dp),
              shape = RoundedCornerShape(16.dp),
              border = BorderStroke(1.dp, Color(0x4D94A3B8)),
            ) {
              Icon(
                Icons.Rounded.Snooze,
                contentDescription = null,
                tint = Color(0xFFCBD5E1),
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text("Snooze 1m", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.titleSmall)
            }
          }
        }
      }
    }
  }
}
