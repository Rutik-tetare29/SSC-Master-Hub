package com.example.focus

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.MainActivity
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay

class FocusBlockActivity : ComponentActivity() {

  private var blockedAppNameState by mutableStateOf("Selected app")
  private var subjectState by mutableStateOf("Study Session")

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    readIntentExtras(intent)
    setContent {
      MyApplicationTheme {
        FocusShieldScreen(
          blockedAppName = blockedAppNameState,
          subjectFallback = subjectState,
          onReturnToHub = {
            val hubIntent =
              Intent(this, MainActivity::class.java).apply {
                addFlags(
                  Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra(FocusBlockerService.EXTRA_OPEN_FOCUS_PAGE, true)
              }
            startActivity(hubIntent)
            finish()
          },
          onGoHome = { goToHomeScreen() },
          onFocusEnded = { finish() },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    readIntentExtras(intent)
  }

  private fun readIntentExtras(intent: Intent?) {
    val name = intent?.getStringExtra(EXTRA_BLOCKED_NAME)?.trim()
    if (!name.isNullOrEmpty()) {
      blockedAppNameState = name
    }
    val subj = intent?.getStringExtra(EXTRA_SUBJECT)?.trim()
    if (!subj.isNullOrEmpty()) {
      subjectState = subj
    }
  }

  private fun goToHomeScreen() {
    val home =
      Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { startActivity(home) }
    finish()
  }

  companion object {
    const val EXTRA_BLOCKED_PKG = "extra_blocked_pkg"
    const val EXTRA_BLOCKED_NAME = "extra_blocked_name"
    const val EXTRA_SUBJECT = "extra_subject"
  }
}

@Composable
private fun FocusShieldScreen(
  blockedAppName: String,
  subjectFallback: String,
  onReturnToHub: () -> Unit,
  onGoHome: () -> Unit,
  onFocusEnded: () -> Unit,
) {
  val context = androidx.compose.ui.platform.LocalContext.current
  var timerState by remember { mutableStateOf(FocusPrefs.loadTimerState(context)) }
  var remainingSec by remember { mutableIntStateOf(timerState.remainingSec()) }

  BackHandler { onGoHome() }

  LaunchedEffect(Unit) {
    while (true) {
      val st = FocusPrefs.loadTimerState(context)
      timerState = st
      val rem = st.remainingSec()
      remainingSec = rem
      if (!st.isBlockingActive()) {
        onFocusEnded()
        break
      }
      delay(500L)
    }
  }

  val progress =
    if (timerState.totalSec > 0) {
      (1f - remainingSec.toFloat() / timerState.totalSec.toFloat()).coerceIn(0f, 1f)
    } else {
      0f
    }

  Surface(
    modifier = Modifier.fillMaxSize(),
    color = MaterialTheme.colorScheme.background,
  ) {
    Box(
      modifier = Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().widthIn(max = 440.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Box(
          modifier =
            Modifier.size(84.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = "Focus Shield Active",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(40.dp),
          )
        }

        Spacer(Modifier.height(20.dp))

        Text(
          text = "Focus Mode Active",
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(8.dp))

        Surface(
          shape = RoundedCornerShape(999.dp),
          color = MaterialTheme.colorScheme.errorContainer,
        ) {
          Text(
            text = "$blockedAppName is blocked until timer ends",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            textAlign = TextAlign.Center,
          )
        }

        Spacer(Modifier.height(24.dp))

        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
          tonalElevation = 2.dp,
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = timerState.subject.ifBlank { subjectFallback }.uppercase(),
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.primary,
              letterSpacing = 1.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
              text = FocusBlockerService.formatTimer(remainingSec),
              style = MaterialTheme.typography.displayLarge,
              fontWeight = FontWeight.ExtraBold,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.testTag("focus_shield_timer"),
            )
            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(
              progress = { progress },
              modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
            )
            Spacer(Modifier.height(12.dp))
            Text(
              text = "Stay locked in on your SSC goal. Distracting apps remain blocked until this timer finishes.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
        }

        Spacer(Modifier.height(28.dp))

        Button(
          onClick = onReturnToHub,
          modifier = Modifier.fillMaxWidth().height(52.dp).testTag("focus_shield_return_hub"),
          shape = RoundedCornerShape(14.dp),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.size(8.dp))
          Text(text = "Back to SSC Master Hub", fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(12.dp))

        OutlinedButton(
          onClick = onGoHome,
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("focus_shield_go_home"),
          shape = RoundedCornerShape(14.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Home,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.size(8.dp))
          Text(text = "Go to Home Screen")
        }

        Spacer(Modifier.height(12.dp))

        val emRemaining = FocusPrefs.getEmergencyRemainingToday(context)
        var emArmed by remember { mutableStateOf(false) }
        OutlinedButton(
          onClick = {
            if (emRemaining <= 0) return@OutlinedButton
            if (!emArmed) {
              emArmed = true
            } else {
              emArmed = false
              FocusBlockerService.sendControlAction(
                context,
                FocusBlockerService.ACTION_EMERGENCY_START,
              )
              onFocusEnded()
            }
          },
          enabled = emRemaining > 0,
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("focus_shield_emergency_btn"),
          shape = RoundedCornerShape(14.dp),
        ) {
          Text(
            text =
              when {
                emRemaining <= 0 ->
                  "Emergency Unlock Used Up Today (0/${FocusPrefs.MAX_DAILY_EMERGENCIES})"
                emArmed ->
                  "Tap Again to Unlock 5 Min ($emRemaining/${FocusPrefs.MAX_DAILY_EMERGENCIES} left)"
                else ->
                  "Emergency Unlock · 5 Min ($emRemaining/${FocusPrefs.MAX_DAILY_EMERGENCIES} left)"
              },
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}
