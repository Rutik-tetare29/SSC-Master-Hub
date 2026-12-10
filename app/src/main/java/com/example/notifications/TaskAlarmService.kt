package com.example.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.focus.FocusBlockerService
import com.example.focus.FocusPrefs

class TaskAlarmService : Service() {

  private val handler = Handler(Looper.getMainLooper())
  private var mediaPlayer: MediaPlayer? = null
  private var vibrator: Vibrator? = null

  private var activeTaskId: String = ""
  private var activeTitle: String = "Study Session"
  private var activeSubject: String = "SSC Study"
  private var activeSubjectKey: String = "qa"
  private var activeStart: String = ""
  private var activeEnd: String = ""
  private var activeDurationMin: Int = 45
  private var activeAutoFocusStarted: Boolean = false

  private val autoStopRunnable = Runnable { stopAlarmCleanly() }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    ensureAlarmChannel(this)
    val action = intent?.action ?: ACTION_RING

    when (action) {
      ACTION_DISMISS -> {
        stopAlarmCleanly()
        return START_NOT_STICKY
      }

      ACTION_SNOOZE -> {
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID).orEmpty().ifBlank { activeTaskId }
        val title = intent?.getStringExtra(EXTRA_TASK_TITLE).orEmpty().ifBlank { activeTitle }
        val subject = intent?.getStringExtra(EXTRA_TASK_SUBJECT).orEmpty().ifBlank { activeSubject }
        val subjectKey =
          intent?.getStringExtra(EXTRA_TASK_SUBJECT_KEY).orEmpty().ifBlank { activeSubjectKey }
        val start = intent?.getStringExtra(EXTRA_TASK_START).orEmpty().ifBlank { activeStart }
        val end = intent?.getStringExtra(EXTRA_TASK_END).orEmpty().ifBlank { activeEnd }
        val dur = intent?.getIntExtra(EXTRA_TASK_DURATION, activeDurationMin) ?: activeDurationMin

        DailyReminderScheduler.scheduleSnoozeAlarm(
          context = this,
          taskId = taskId,
          title = title,
          subject = subject,
          subjectKey = subjectKey,
          start = start,
          end = end,
          durationMin = dur,
          snoozeMinutes = SNOOZE_MINUTES,
        )
        stopAlarmCleanly()
        return START_NOT_STICKY
      }

      ACTION_START_STUDY -> {
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID).orEmpty().ifBlank { activeTaskId }
        val subject = intent?.getStringExtra(EXTRA_TASK_SUBJECT).orEmpty().ifBlank { activeSubject }
        val subjectKey =
          intent?.getStringExtra(EXTRA_TASK_SUBJECT_KEY).orEmpty().ifBlank { activeSubjectKey }
        val dur =
          (intent?.getIntExtra(EXTRA_TASK_DURATION, activeDurationMin) ?: activeDurationMin)
            .coerceIn(5, 360)
        if (!FocusPrefs.loadTimerState(this).active) {
          runCatching {
            FocusBlockerService.startFocus(
              context = this,
              focusMin = dur,
              breakMin = 0,
              subject = subject,
              taskId = taskId,
              mode = "focus",
            )
          }
        }
        val openHub =
          Intent(this, MainActivity::class.java).apply {
            addFlags(
              Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(DailyReminderScheduler.EXTRA_OPEN_ROUTE, "focus")
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_SUBJECT_KEY, subjectKey)
            putExtra(EXTRA_TASK_DURATION, dur)
          }
        runCatching { startActivity(openHub) }
        stopAlarmCleanly()
        return START_NOT_STICKY
      }

      else -> {
        activeTaskId = intent?.getStringExtra(EXTRA_TASK_ID).orEmpty()
        activeTitle =
          intent?.getStringExtra(EXTRA_TASK_TITLE)?.trim().orEmpty().ifEmpty { "Scheduled Study Task" }
        activeSubject =
          intent?.getStringExtra(EXTRA_TASK_SUBJECT)?.trim().orEmpty().ifEmpty { "SSC Study" }
        activeSubjectKey =
          intent?.getStringExtra(EXTRA_TASK_SUBJECT_KEY)?.trim().orEmpty().ifEmpty { "qa" }
        activeStart = intent?.getStringExtra(EXTRA_TASK_START).orEmpty()
        activeEnd = intent?.getStringExtra(EXTRA_TASK_END).orEmpty()
        activeDurationMin = intent?.getIntExtra(EXTRA_TASK_DURATION, 45)?.coerceIn(5, 360) ?: 45
        activeAutoFocusStarted =
          intent?.getBooleanExtra(EXTRA_AUTO_FOCUS_STARTED, false) ?: false

        val notif = buildRingingNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          startForeground(
            NOTIF_ID_RINGING,
            notif,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
          )
        } else {
          startForeground(NOTIF_ID_RINGING, notif)
        }

        startAlarmSoundAndVibration()
        launchAlarmActivity()

        handler.removeCallbacks(autoStopRunnable)
        handler.postDelayed(autoStopRunnable, AUTO_SILENCE_MS)
        return START_NOT_STICKY
      }
    }
  }

  override fun onDestroy() {
    handler.removeCallbacks(autoStopRunnable)
    stopSoundAndVibration()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun buildAlarmActivityIntent(): Intent {
    return Intent(this, TaskAlarmActivity::class.java).apply {
      addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or
          Intent.FLAG_ACTIVITY_CLEAR_TOP or
          Intent.FLAG_ACTIVITY_SINGLE_TOP or
          Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
      )
      putExtra(EXTRA_TASK_ID, activeTaskId)
      putExtra(EXTRA_TASK_TITLE, activeTitle)
      putExtra(EXTRA_TASK_SUBJECT, activeSubject)
      putExtra(EXTRA_TASK_SUBJECT_KEY, activeSubjectKey)
      putExtra(EXTRA_TASK_START, activeStart)
      putExtra(EXTRA_TASK_END, activeEnd)
      putExtra(EXTRA_TASK_DURATION, activeDurationMin)
      putExtra(EXTRA_AUTO_FOCUS_STARTED, activeAutoFocusStarted)
    }
  }

  private fun launchAlarmActivity() {
    runCatching { startActivity(buildAlarmActivityIntent()) }
  }

  private fun buildRingingNotification(): Notification {
    val fullScreenPi =
      PendingIntent.getActivity(
        this,
        6101,
        buildAlarmActivityIntent(),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val dismissIntent = Intent(this, TaskAlarmService::class.java).setAction(ACTION_DISMISS)
    val dismissPi =
      PendingIntent.getService(
        this,
        6102,
        dismissIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val snoozeIntent =
      Intent(this, TaskAlarmService::class.java).apply {
        action = ACTION_SNOOZE
        putExtra(EXTRA_TASK_ID, activeTaskId)
        putExtra(EXTRA_TASK_TITLE, activeTitle)
        putExtra(EXTRA_TASK_SUBJECT, activeSubject)
        putExtra(EXTRA_TASK_SUBJECT_KEY, activeSubjectKey)
        putExtra(EXTRA_TASK_START, activeStart)
        putExtra(EXTRA_TASK_END, activeEnd)
        putExtra(EXTRA_TASK_DURATION, activeDurationMin)
      }
    val snoozePi =
      PendingIntent.getService(
        this,
        6103,
        snoozeIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val startIntent =
      Intent(this, TaskAlarmService::class.java).apply {
        action = ACTION_START_STUDY
        putExtra(EXTRA_TASK_ID, activeTaskId)
        putExtra(EXTRA_TASK_SUBJECT, activeSubject)
        putExtra(EXTRA_TASK_SUBJECT_KEY, activeSubjectKey)
        putExtra(EXTRA_TASK_DURATION, activeDurationMin)
      }
    val startPi =
      PendingIntent.getService(
        this,
        6104,
        startIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val slotText =
      when {
        activeStart.isNotEmpty() && activeEnd.isNotEmpty() -> "$activeStart – $activeEnd"
        activeStart.isNotEmpty() -> "Starts at $activeStart"
        else -> "${activeDurationMin} min session"
      }
    val focusBanner =
      if (activeAutoFocusStarted) " · Focus Mode ON" else ""

    return NotificationCompat.Builder(this, CHANNEL_TASK_ALARMS)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("Study Alarm: $activeSubject")
      .setContentText("$activeTitle · $slotText$focusBanner")
      .setStyle(
        NotificationCompat.BigTextStyle()
          .bigText(
            "$activeTitle\n$activeSubject · $slotText (${activeDurationMin} min)" +
              if (activeAutoFocusStarted) "\nFocus Mode started automatically and selected apps are locked." else ""
          )
      )
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setAutoCancel(false)
      .setSilent(true) // MediaPlayer plays the alarm ringtone directly on USAGE_ALARM
      .setContentIntent(fullScreenPi)
      .setFullScreenIntent(fullScreenPi, true)
      .addAction(0, if (activeAutoFocusStarted) "Open Focus" else "Start Focus", startPi)
      .addAction(0, "Snooze 5m", snoozePi)
      .addAction(0, "Dismiss", dismissPi)
      .build()
  }

  private fun startAlarmSoundAndVibration() {
    stopSoundAndVibration()
    val alarmUri =
      RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    if (alarmUri != null) {
      runCatching {
        val player =
          MediaPlayer().apply {
            setAudioAttributes(
              AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            )
            setDataSource(this@TaskAlarmService, alarmUri)
            isLooping = true
            prepare()
            start()
          }
        mediaPlayer = player
      }
    }

    runCatching {
      val vib =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
          vm?.defaultVibrator
        } else {
          @Suppress("DEPRECATION")
          getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
      vibrator = vib
      if (vib != null && vib.hasVibrator()) {
        val pattern = longArrayOf(0L, 500L, 400L, 500L, 800L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
        } else {
          @Suppress("DEPRECATION")
          vib.vibrate(pattern, 0)
        }
      }
    }
  }

  private fun stopSoundAndVibration() {
    runCatching {
      mediaPlayer?.let { mp ->
        if (mp.isPlaying) mp.stop()
        mp.release()
      }
    }
    mediaPlayer = null
    runCatching { vibrator?.cancel() }
    vibrator = null
  }

  private fun stopAlarmCleanly() {
    handler.removeCallbacks(autoStopRunnable)
    stopSoundAndVibration()
    sendBroadcast(Intent(ACTION_ALARM_STOPPED).setPackage(packageName))
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  companion object {
    const val CHANNEL_TASK_ALARMS = "ssc_task_start_alarms_channel"
    const val NOTIF_ID_RINGING = 6100
    const val SNOOZE_MINUTES = 5
    private const val AUTO_SILENCE_MS = 2 * 60 * 1000L

    const val ACTION_RING = "com.example.notifications.ACTION_TASK_ALARM_RING"
    const val ACTION_DISMISS = "com.example.notifications.ACTION_TASK_ALARM_DISMISS"
    const val ACTION_SNOOZE = "com.example.notifications.ACTION_TASK_ALARM_SNOOZE"
    const val ACTION_START_STUDY = "com.example.notifications.ACTION_TASK_ALARM_START_STUDY"
    const val ACTION_ALARM_STOPPED = "com.example.notifications.ACTION_TASK_ALARM_STOPPED"

    const val EXTRA_TASK_ID = "extra_alarm_task_id"
    const val EXTRA_TASK_TITLE = "extra_alarm_task_title"
    const val EXTRA_TASK_SUBJECT = "extra_alarm_task_subject"
    const val EXTRA_TASK_SUBJECT_KEY = "extra_alarm_task_subject_key"
    const val EXTRA_TASK_START = "extra_alarm_task_start"
    const val EXTRA_TASK_END = "extra_alarm_task_end"
    const val EXTRA_TASK_DURATION = "extra_alarm_task_duration"
    const val EXTRA_AUTO_FOCUS_STARTED = "extra_alarm_auto_focus_started"

    fun ensureAlarmChannel(context: Context) {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
      val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val channel =
        NotificationChannel(
            CHANNEL_TASK_ALARMS,
            "Daily Task Start Alarms",
            NotificationManager.IMPORTANCE_HIGH,
          )
          .apply {
            description = "Rings with alarm sound and vibration at each daily study task's scheduled start time"
            setSound(null, null) // Sound played via MediaPlayer on USAGE_ALARM stream
            enableVibration(false) // Controlled directly by TaskAlarmService
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
          }
      nm.createNotificationChannel(channel)
    }

    fun startRinging(
      context: Context,
      taskId: String,
      title: String,
      subject: String,
      subjectKey: String,
      start: String,
      end: String,
      durationMin: Int,
      autoFocusStarted: Boolean = false,
    ) {
      val intent =
        Intent(context, TaskAlarmService::class.java).apply {
          action = ACTION_RING
          putExtra(EXTRA_TASK_ID, taskId)
          putExtra(EXTRA_TASK_TITLE, title)
          putExtra(EXTRA_TASK_SUBJECT, subject)
          putExtra(EXTRA_TASK_SUBJECT_KEY, subjectKey)
          putExtra(EXTRA_TASK_START, start)
          putExtra(EXTRA_TASK_END, end)
          putExtra(EXTRA_TASK_DURATION, durationMin)
          putExtra(EXTRA_AUTO_FOCUS_STARTED, autoFocusStarted)
        }
      ContextCompat.startForegroundService(context, intent)
    }

    fun sendDismiss(context: Context) {
      val intent = Intent(context, TaskAlarmService::class.java).setAction(ACTION_DISMISS)
      runCatching { context.startService(intent) }
    }

    fun sendSnooze(
      context: Context,
      taskId: String,
      title: String,
      subject: String,
      subjectKey: String,
      start: String,
      end: String,
      durationMin: Int,
    ) {
      val intent =
        Intent(context, TaskAlarmService::class.java).apply {
          action = ACTION_SNOOZE
          putExtra(EXTRA_TASK_ID, taskId)
          putExtra(EXTRA_TASK_TITLE, title)
          putExtra(EXTRA_TASK_SUBJECT, subject)
          putExtra(EXTRA_TASK_SUBJECT_KEY, subjectKey)
          putExtra(EXTRA_TASK_START, start)
          putExtra(EXTRA_TASK_END, end)
          putExtra(EXTRA_TASK_DURATION, durationMin)
        }
      runCatching { context.startService(intent) }
    }

    fun sendStartStudy(
      context: Context,
      taskId: String,
      subject: String = "",
      subjectKey: String,
      durationMin: Int,
    ) {
      val intent =
        Intent(context, TaskAlarmService::class.java).apply {
          action = ACTION_START_STUDY
          putExtra(EXTRA_TASK_ID, taskId)
          if (subject.isNotBlank()) putExtra(EXTRA_TASK_SUBJECT, subject)
          putExtra(EXTRA_TASK_SUBJECT_KEY, subjectKey)
          putExtra(EXTRA_TASK_DURATION, durationMin)
        }
      runCatching { context.startService(intent) }
    }
  }
}
