package com.example.notifications

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.ui.theme.MyApplicationTheme

class TaskAlarmActivity : ComponentActivity() {

  private var taskId by mutableStateOf("")
  private var taskTitle by mutableStateOf("Scheduled Study Task")
  private var taskSubject by mutableStateOf("SSC Study")
  private var taskSubjectKey by mutableStateOf("qa")
  private var taskStart by mutableStateOf("")
  private var taskEnd by mutableStateOf("")
  private var taskDurationMin by mutableIntStateOf(45)
  private var autoFocusStarted by mutableStateOf(false)

  private val stopReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == TaskAlarmService.ACTION_ALARM_STOPPED) {
          finish()
        }
      }
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    configureWakeAndLockscreen()
    readAlarmExtras(intent)

    ContextCompat.registerReceiver(
      this,
      stopReceiver,
      IntentFilter(TaskAlarmService.ACTION_ALARM_STOPPED),
      ContextCompat.RECEIVER_NOT_EXPORTED,
    )

    setContent {
      MyApplicationTheme {
        TaskAlarmRingingScreen(
          title = taskTitle,
          subject = taskSubject,
          start = taskStart,
          end = taskEnd,
          durationMin = taskDurationMin,
          autoFocusStarted = autoFocusStarted,
          onStartStudying = {
            TaskAlarmService.sendStartStudy(
              context = this,
              taskId = taskId,
              subject = taskSubject,
              subjectKey = taskSubjectKey,
              durationMin = taskDurationMin,
            )
            finish()
          },
          onSnooze = {
            TaskAlarmService.sendSnooze(
              context = this,
              taskId = taskId,
              title = taskTitle,
              subject = taskSubject,
              subjectKey = taskSubjectKey,
              start = taskStart,
              end = taskEnd,
              durationMin = taskDurationMin,
            )
            finish()
          },
          onDismiss = {
            TaskAlarmService.sendDismiss(this)
            finish()
          },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    readAlarmExtras(intent)
  }

  override fun onDestroy() {
    runCatching { unregisterReceiver(stopReceiver) }
    super.onDestroy()
  }

  private fun configureWakeAndLockscreen() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
      val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
      runCatching { km?.requestDismissKeyguard(this, null) }
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
          WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
          WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
      )
    }
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
  }

  private fun readAlarmExtras(intent: Intent?) {
    if (intent == null) return
    taskId = intent.getStringExtra(TaskAlarmService.EXTRA_TASK_ID).orEmpty()
    taskTitle =
      intent.getStringExtra(TaskAlarmService.EXTRA_TASK_TITLE)?.trim().orEmpty()
        .ifEmpty { "Scheduled Study Task" }
    taskSubject =
      intent.getStringExtra(TaskAlarmService.EXTRA_TASK_SUBJECT)?.trim().orEmpty()
        .ifEmpty { "SSC Study" }
    taskSubjectKey =
      intent.getStringExtra(TaskAlarmService.EXTRA_TASK_SUBJECT_KEY)?.trim().orEmpty()
        .ifEmpty { "qa" }
    taskStart = intent.getStringExtra(TaskAlarmService.EXTRA_TASK_START).orEmpty()
    taskEnd = intent.getStringExtra(TaskAlarmService.EXTRA_TASK_END).orEmpty()
    taskDurationMin = intent.getIntExtra(TaskAlarmService.EXTRA_TASK_DURATION, 45).coerceIn(5, 360)
    autoFocusStarted = intent.getBooleanExtra(TaskAlarmService.EXTRA_AUTO_FOCUS_STARTED, false)
  }
}

@Composable
private fun TaskAlarmRingingScreen(
  title: String,
  subject: String,
  start: String,
  end: String,
  durationMin: Int,
  autoFocusStarted: Boolean,
  onStartStudying: () -> Unit,
  onSnooze: () -> Unit,
  onDismiss: () -> Unit,
) {
  BackHandler { onDismiss() }

  val pulse = rememberInfiniteTransition(label = "alarm_pulse")
  val ringScale by
    pulse.animateFloat(
      initialValue = 0.94f,
      targetValue = 1.12f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "ring_scale",
    )

  val timeRangeText =
    when {
      start.isNotEmpty() && end.isNotEmpty() -> "$start – $end"
      start.isNotEmpty() -> start
      else -> "Now"
    }

  Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Box(
      modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().widthIn(max = 440.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Box(
            modifier =
              Modifier.size(124.dp)
                .scale(ringScale)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
          )
          Box(
            modifier =
              Modifier.size(86.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Rounded.Alarm,
              contentDescription = "Study Task Alarm",
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(44.dp),
            )
          }
        }

        Spacer(Modifier.height(22.dp))

        Surface(
          shape = RoundedCornerShape(999.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
          Text(
            text = subject.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
          )
        }

        Spacer(Modifier.height(14.dp))

        Text(
          text = start.ifEmpty { "Time to Study" },
          style = MaterialTheme.typography.displayLarge,
          fontWeight = FontWeight.ExtraBold,
          color = MaterialTheme.colorScheme.onBackground,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag("task_alarm_time"),
        )

        Spacer(Modifier.height(10.dp))

        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
          tonalElevation = 2.dp,
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = "TIME TO START YOUR DAILY TASK",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              letterSpacing = 1.sp,
              color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
              text = title,
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onSurface,
              textAlign = TextAlign.Center,
              modifier = Modifier.testTag("task_alarm_title"),
            )
            Spacer(Modifier.height(8.dp))
            Text(
              text = "$timeRangeText · $durationMin min planned",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
            if (autoFocusStarted) {
              Spacer(Modifier.height(10.dp))
              Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
              ) {
                Text(
                  text = "FOCUS MODE AUTO-STARTED · APPS LOCKED",
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
              }
            }
          }
        }

        Spacer(Modifier.height(28.dp))

        Button(
          onClick = onStartStudying,
          modifier = Modifier.fillMaxWidth().height(54.dp).testTag("task_alarm_start_focus"),
          shape = RoundedCornerShape(16.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
          )
          Spacer(Modifier.size(8.dp))
          Text(
            text =
              if (autoFocusStarted) "Open Focus Mode (${durationMin}m Active)"
              else "Start Focus Mode (${durationMin}m)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
        }

        Spacer(Modifier.height(12.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          OutlinedButton(
            onClick = onSnooze,
            modifier = Modifier.weight(1f).height(52.dp).testTag("task_alarm_snooze"),
            shape = RoundedCornerShape(14.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Snooze,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(6.dp))
            Text(text = "Snooze 5m", fontWeight = FontWeight.SemiBold)
          }

          OutlinedButton(
            onClick = onDismiss,
            modifier = Modifier.weight(1f).height(52.dp).testTag("task_alarm_dismiss"),
            shape = RoundedCornerShape(14.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Close,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(6.dp))
            Text(text = "Dismiss", fontWeight = FontWeight.SemiBold)
          }
        }

        Spacer(Modifier.height(8.dp))

        TextButton(onClick = onDismiss) {
          Text(
            text =
              if (autoFocusStarted)
                "Focus Mode is already running — Dismiss stops the alarm sound only"
              else "Alarm silences automatically after 2 minutes",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      }
    }
  }
}
