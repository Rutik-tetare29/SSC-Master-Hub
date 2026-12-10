package com.example.focus

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

class FocusBlockerService : Service() {

  private val handler = Handler(Looper.getMainLooper())
  private var overlayController: FocusOverlayController? = null
  private lateinit var foregroundTracker: ForegroundAppTracker

  private var lastDismissedAtMs: Long = 0L
  private var lastDismissedPkg: String? = null
  private var lastHomeKickMs: Long = 0L
  private var lastShieldLaunchMs: Long = 0L
  private var lastNotifUpdateSec: Int = -1
  private var lastNotifPaused: Boolean? = null
  private var lastNotifEmergency: Boolean? = null
  private var lastNotifEmergencySec: Int = -1
  private var lastNotifMode: String? = null
  private var lastNotifBlockedCount: Int = -1
  private var screenReceiverRegistered: Boolean = false

  private val screenReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
          Intent.ACTION_SCREEN_ON,
          Intent.ACTION_USER_PRESENT -> {
            handler.removeCallbacks(monitorRunnable)
            handler.post(monitorRunnable)
          }
        }
      }
    }

  private val monitorRunnable =
    object : Runnable {
      override fun run() {
        tickAndMonitor()
      }
    }

  override fun onCreate() {
    super.onCreate()
    ensureNotificationChannels()
    foregroundTracker = ForegroundAppTracker(packageName)

    val screenFilter =
      IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_USER_PRESENT)
      }
    runCatching {
      ContextCompat.registerReceiver(
        this,
        screenReceiver,
        screenFilter,
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
      screenReceiverRegistered = true
    }

    overlayController =
      FocusOverlayController(
        context = this,
        onReturnToHub = {
          val now = System.currentTimeMillis()
          lastDismissedAtMs = now
          lastDismissedPkg = null
          foregroundTracker.reset(packageName)
          val hubIntent =
            Intent(this, MainActivity::class.java).apply {
              addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                  Intent.FLAG_ACTIVITY_CLEAR_TOP or
                  Intent.FLAG_ACTIVITY_SINGLE_TOP
              )
              putExtra(EXTRA_OPEN_FOCUS_PAGE, true)
            }
          runCatching { startActivity(hubIntent) }
          handler.postDelayed({ overlayController?.hide() }, 180L)
        },
        onGoHome = {
          val now = System.currentTimeMillis()
          lastDismissedAtMs = now
          foregroundTracker.reset(null)
          sendUserToHomeScreen()
          handler.postDelayed({ overlayController?.hide() }, 220L)
        },
        onEmergencyUnlock = {
          triggerEmergencyUnlock()
        },
      )
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    ensureNotificationChannels()
    val action = intent?.action

    when (action) {
      ACTION_START -> {
        val focusMin = intent.getIntExtra(EXTRA_FOCUS_MIN, 25).coerceIn(1, 360)
        val subject = intent.getStringExtra(EXTRA_SUBJECT).orEmpty().ifBlank { "Quant" }
        val taskId = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
        val durationSec = focusMin * 60
        val current = FocusPrefs.loadTimerState(this)
        val newState =
          FocusTimerState(
            active = true,
            mode = "focus",
            endTimeMillis = System.currentTimeMillis() + durationSec * 1000L,
            totalSec = durationSec,
            paused = false,
            pausedLeftSec = durationSec,
            focusMin = focusMin,
            breakMin = 0,
            subject = subject,
            taskId = taskId,
            cycles = current.cycles,
            emergencyActive = false,
            emergencyEndTimeMillis = 0L,
          )
        FocusPrefs.saveTimerState(this, newState)
        foregroundTracker.reset(packageName)
        lastDismissedAtMs = 0L
        lastDismissedPkg = null
        lastHomeKickMs = 0L
        lastShieldLaunchMs = 0L
        overlayController?.hide()
        promoteToForeground(newState)
        broadcastState(newState)
        scheduleNextTick()
      }

      ACTION_PAUSE -> {
        val state = FocusPrefs.loadTimerState(this)
        if (state.active && !state.paused && !state.emergencyActive) {
          val left = state.remainingSec()
          val updated = state.copy(paused = true, pausedLeftSec = left, endTimeMillis = 0L)
          FocusPrefs.saveTimerState(this, updated)
          promoteToForeground(updated)
          broadcastState(updated)
        }
        scheduleNextTick()
      }

      ACTION_RESUME -> {
        val state = FocusPrefs.loadTimerState(this)
        if (state.active && (state.paused || state.emergencyActive)) {
          val left = state.pausedLeftSec.coerceAtLeast(1)
          val updated =
            state.copy(
              paused = false,
              emergencyActive = false,
              emergencyEndTimeMillis = 0L,
              endTimeMillis = System.currentTimeMillis() + left * 1000L,
            )
          FocusPrefs.saveTimerState(this, updated)
          foregroundTracker.reset(null)
          promoteToForeground(updated)
          broadcastState(updated)
        }
        scheduleNextTick()
      }

      ACTION_EMERGENCY_START -> {
        triggerEmergencyUnlock()
        scheduleNextTick()
      }

      ACTION_EMERGENCY_RESUME -> {
        resumeFromEmergency(autoExpired = false)
        scheduleNextTick()
      }

      ACTION_STOP -> {
        val logPartial = intent.getBooleanExtra(EXTRA_LOG_PARTIAL, true)
        val state = FocusPrefs.loadTimerState(this)
        if (state.active && logPartial && state.mode == "focus") {
          val elapsedSec = (state.totalSec - state.remainingSec()).coerceAtLeast(0)
          val elapsedMin = elapsedSec / 60
          if (elapsedMin >= 1) {
            FocusPrefs.appendPendingLog(
              context = this,
              minutes = elapsedMin,
              subject = state.subject,
              taskId = state.taskId,
            )
          }
        }
        FocusPrefs.clearActiveTimer(this)
        overlayController?.hide()
        broadcastState(FocusPrefs.loadTimerState(this))
        stopSelfCleanly()
        return START_NOT_STICKY
      }

      ACTION_REFRESH -> {
        val state = FocusPrefs.loadTimerState(this)
        if (state.active) {
          promoteToForeground(state)
          broadcastState(state)
          scheduleNextTick()
        } else {
          stopSelfCleanly()
          return START_NOT_STICKY
        }
      }

      else -> {
        val state = FocusPrefs.loadTimerState(this)
        if (state.active && (state.paused || state.emergencyActive || state.remainingSec() > 0)) {
          promoteToForeground(state)
          broadcastState(state)
          scheduleNextTick()
        } else if (state.active) {
          promoteToForeground(state)
          handleBlockFinished(state)
        } else {
          stopSelfCleanly()
          return START_NOT_STICKY
        }
      }
    }

    return START_STICKY
  }

  private fun triggerEmergencyUnlock() {
    val state = FocusPrefs.loadTimerState(this)
    if (!state.active || state.emergencyActive) return
    val now = System.currentTimeMillis()
    val focusLeft = state.remainingSec(now).coerceAtLeast(1)
    if (!FocusPrefs.consumeEmergencyPass(this)) {
      broadcastState(state)
      return
    }
    val emergencyEnd = now + FocusPrefs.EMERGENCY_DURATION_SEC * 1000L
    val updated =
      state.copy(
        paused = true,
        pausedLeftSec = focusLeft,
        endTimeMillis = 0L,
        emergencyActive = true,
        emergencyEndTimeMillis = emergencyEnd,
      )
    FocusPrefs.saveTimerState(this, updated)
    overlayController?.hide()
    foregroundTracker.reset(null)
    val remainingPasses = FocusPrefs.getEmergencyRemainingToday(this)
    promoteToForeground(updated)
    broadcastState(updated)
    postAlertNotification(
      title = "Emergency Unlock active (5:00)",
      body = "Apps temporarily unlocked for 5 minutes ($remainingPasses/${FocusPrefs.MAX_DAILY_EMERGENCIES} left today). Focus Mode will resume automatically.",
    )
  }

  private fun resumeFromEmergency(autoExpired: Boolean) {
    val state = FocusPrefs.loadTimerState(this)
    if (!state.active || !state.emergencyActive) return
    val now = System.currentTimeMillis()
    val left = state.pausedLeftSec.coerceAtLeast(1)
    val updated =
      state.copy(
        paused = false,
        emergencyActive = false,
        emergencyEndTimeMillis = 0L,
        endTimeMillis = now + left * 1000L,
      )
    FocusPrefs.saveTimerState(this, updated)
    foregroundTracker.reset(null)
    lastDismissedAtMs = 0L
    lastDismissedPkg = null
    promoteToForeground(updated)
    broadcastState(updated)
    if (autoExpired) {
      postAlertNotification(
        title = "Emergency 5 min ended — Focus resumed",
        body = "Your ${formatTimer(left)} remaining focus timer is running again and blocked apps are re-locked.",
      )
    }
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    // Keep Focus Mode running even if the user swipes SSC Master Hub away from Recents.
    val state = FocusPrefs.loadTimerState(this)
    if (state.active) {
      promoteToForeground(state)
      scheduleServiceKeepAlive()
    }
    super.onTaskRemoved(rootIntent)
  }

  override fun onDestroy() {
    handler.removeCallbacks(monitorRunnable)
    overlayController?.hide()
    if (screenReceiverRegistered) {
      runCatching { unregisterReceiver(screenReceiver) }
      screenReceiverRegistered = false
    }
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun sendUserToHomeScreen() {
    val homeIntent =
      Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { startActivity(homeIntent) }
  }

  private fun isScreenInteractive(): Boolean {
    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return pm.isInteractive
  }

  private fun scheduleServiceKeepAlive() {
    runCatching {
      val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
      val restartIntent =
        Intent(applicationContext, FocusBlockerService::class.java).setAction(ACTION_REFRESH)
      val pi =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          PendingIntent.getForegroundService(
            applicationContext,
            109,
            restartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        } else {
          PendingIntent.getService(
            applicationContext,
            109,
            restartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        }
      alarmManager.set(
        AlarmManager.ELAPSED_REALTIME_WAKEUP,
        SystemClock.elapsedRealtime() + 1000L,
        pi,
      )
    }
  }

  private fun scheduleNextTick() {
    handler.removeCallbacks(monitorRunnable)
    val delayMs = if (isScreenInteractive()) POLL_INTERVAL_MS else IDLE_SCREEN_OFF_POLL_MS
    handler.postDelayed(monitorRunnable, delayMs)
  }

  private fun tickAndMonitor() {
    val state = FocusPrefs.loadTimerState(this)
    if (!state.active) {
      stopSelfCleanly()
      return
    }

    val now = System.currentTimeMillis()

    // Handle active 5-minute Emergency Unlock window
    if (state.emergencyActive) {
      val emLeft = state.emergencyRemainingSec(now)
      if (emLeft <= 0) {
        resumeFromEmergency(autoExpired = true)
        scheduleNextTick()
        return
      }
      overlayController?.hide()
      val blockedCount = FocusPrefs.getBlockedPackages(this).size
      if (
        emLeft != lastNotifEmergencySec ||
          lastNotifEmergency != true ||
          blockedCount != lastNotifBlockedCount
      ) {
        updateOngoingNotification(state, state.remainingSec(now), emLeft, blockedCount)
        broadcastState(state)
      }
      scheduleNextTick()
      return
    }

    val left = state.remainingSec(now)

    if (!state.paused && left <= 0) {
      overlayController?.hide()
      handleBlockFinished(state)
      return
    }

    val blockedPkgs = FocusPrefs.getBlockedPackages(this)
    if (
      left != lastNotifUpdateSec ||
        state.paused != lastNotifPaused ||
        lastNotifEmergency != false ||
        state.mode != lastNotifMode ||
        blockedPkgs.size != lastNotifBlockedCount
    ) {
      updateOngoingNotification(state, left, 0, blockedPkgs.size)
      overlayController?.updateCountdownIfShowing(state.subject, left, state.totalSec)
      broadcastState(state)
    }

    if (state.isBlockingActive(now) && blockedPkgs.isNotEmpty() && isScreenInteractive()) {
      checkAndBlockForegroundApp(blockedPkgs, state, now, left)
    } else if (!state.isBlockingActive(now)) {
      overlayController?.hide()
    }

    scheduleNextTick()
  }

  private fun handleBlockFinished(state: FocusTimerState) {
    overlayController?.hide()
    // Manual Focus Mode: log completed minutes, unlock all apps, and STOP cleanly.
    // Never auto-start a break timer or another focus session.
    val loggedMin = state.focusMin.coerceAtLeast(1)
    FocusPrefs.appendPendingLog(
      context = this,
      minutes = loggedMin,
      subject = state.subject,
      taskId = state.taskId,
    )
    val nextCycles = state.cycles + 1
    FocusPrefs.saveTimerState(
      this,
      state.copy(
        active = false,
        endTimeMillis = 0L,
        paused = false,
        pausedLeftSec = 0,
        emergencyActive = false,
        emergencyEndTimeMillis = 0L,
        cycles = nextCycles,
      ),
    )
    postAlertNotification(
      title = "Focus timer complete (+${loggedMin} min logged)",
      body = "All blocked apps are now unlocked. Start Focus Mode manually whenever you want your next study session.",
    )
    broadcastState(FocusPrefs.loadTimerState(this))
    stopSelfCleanly()
  }

  private fun checkAndBlockForegroundApp(
    blockedPackages: Set<String>,
    state: FocusTimerState,
    now: Long,
    remainingSec: Int,
  ) {
    if (!InstalledAppsProvider.hasUsageStatsPermission(this)) {
      overlayController?.hide()
      return
    }

    val detection = detectForeground(blockedPackages, now)

    if (overlayController?.isShowing == true) {
      if (detection.topNonSystemPackage == packageName) {
        overlayController?.hide()
      } else if (detection.blockedPackage != null && now - lastHomeKickMs > HOME_KICK_COOLDOWN_MS) {
        lastHomeKickMs = now
        sendUserToHomeScreen()
      }
      return
    }

    val blockedPkg = detection.blockedPackage ?: return

    if (
      lastDismissedAtMs > 0L &&
        now - lastDismissedAtMs < DISMISS_GRACE_MS &&
        detection.blockedResumeTimestampMs in 1L..lastDismissedAtMs &&
        (lastDismissedPkg == null || lastDismissedPkg == blockedPkg)
    ) {
      return
    }

    lastDismissedPkg = blockedPkg
    val blockedAppName = InstalledAppsProvider.getAppLabel(this, blockedPkg)

    val overlayShown =
      overlayController?.showOrUpdate(
        blockedPkg = blockedPkg,
        blockedAppName = blockedAppName,
        subject = state.subject,
        remainingSec = remainingSec,
        totalSec = state.totalSec,
      ) == true

    if (overlayShown) {
      if (now - lastHomeKickMs > HOME_KICK_COOLDOWN_MS) {
        lastHomeKickMs = now
        sendUserToHomeScreen()
      }
      return
    }

    if (now - lastShieldLaunchMs < SHIELD_DEBOUNCE_MS) return
    lastShieldLaunchMs = now
    sendUserToHomeScreen()

    val shieldIntent =
      Intent(this, FocusBlockActivity::class.java).apply {
        addFlags(
          Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP or
            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
        putExtra(FocusBlockActivity.EXTRA_BLOCKED_PKG, blockedPkg)
        putExtra(FocusBlockActivity.EXTRA_BLOCKED_NAME, blockedAppName)
        putExtra(FocusBlockActivity.EXTRA_SUBJECT, state.subject)
      }

    runCatching { startActivity(shieldIntent) }
    postBlockedFallbackNotification(blockedAppName, remainingSec, shieldIntent)
  }

  private fun detectForeground(
    blockedPackages: Set<String>,
    now: Long,
  ): ForegroundDetectionResult {
    val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
      ?: return ForegroundDetectionResult(null, 0L, null)

    val samples = ArrayList<UsageEventSample>(64)
    val events = runCatching { usm.queryEvents(now - EVENT_WINDOW_MS, now) }.getOrNull()
    if (events != null) {
      val ev = UsageEvents.Event()
      while (events.hasNextEvent()) {
        events.getNextEvent(ev)
        val pkg = ev.packageName ?: continue
        val type = ev.eventType
        if (
          ForegroundAppTracker.isResumeEvent(type) ||
            ForegroundAppTracker.isPauseOrStopEvent(type)
        ) {
          samples.add(
            UsageEventSample(
              packageName = pkg,
              className = ev.className.orEmpty(),
              eventType = type,
              timestampMs = ev.timeStamp,
            )
          )
        }
      }
    }

    var recentPkg: String? = null
    var recentTs = 0L
    if (samples.isEmpty()) {
      val stats =
        runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000L, now)
          }
          .getOrNull()
      val recent =
        stats
          ?.filter {
            !it.packageName.isNullOrBlank() &&
              !ForegroundAppTracker.isTransientSystemPackage(it.packageName) &&
              it.lastTimeUsed > now - 20_000L
          }
          ?.maxByOrNull { it.lastTimeUsed }
      if (recent != null) {
        recentPkg = recent.packageName
        recentTs = recent.lastTimeUsed
      }
    }

    return foregroundTracker.evaluate(
      events = samples,
      blockedPackages = blockedPackages,
      recentStatsPackage = recentPkg,
      recentStatsLastTimeUsed = recentTs,
      nowMs = now,
    )
  }

  private fun promoteToForeground(state: FocusTimerState) {
    val blockedCount = FocusPrefs.getBlockedPackages(this).size
    val left = state.remainingSec()
    val emLeft = state.emergencyRemainingSec()
    val notification = buildOngoingNotification(state, left, emLeft, blockedCount)
    lastNotifUpdateSec = left
    lastNotifPaused = state.paused
    lastNotifEmergency = state.emergencyActive
    lastNotifEmergencySec = emLeft
    lastNotifMode = state.mode
    lastNotifBlockedCount = blockedCount

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(
        NOTIF_ID_ONGOING,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
      )
    } else {
      startForeground(NOTIF_ID_ONGOING, notification)
    }
  }

  private fun updateOngoingNotification(
    state: FocusTimerState,
    leftSec: Int,
    emergencyLeftSec: Int,
    blockedCount: Int,
  ) {
    lastNotifUpdateSec = leftSec
    lastNotifPaused = state.paused
    lastNotifEmergency = state.emergencyActive
    lastNotifEmergencySec = emergencyLeftSec
    lastNotifMode = state.mode
    lastNotifBlockedCount = blockedCount
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    nm.notify(NOTIF_ID_ONGOING, buildOngoingNotification(state, leftSec, emergencyLeftSec, blockedCount))
  }

  private fun buildOngoingNotification(
    state: FocusTimerState,
    leftSec: Int,
    emergencyLeftSec: Int,
    blockedCount: Int,
  ): Notification {
    val timeStr = formatTimer(leftSec)
    val emStr = formatTimer(emergencyLeftSec)
    val title =
      when {
        state.emergencyActive -> "Emergency Unlock · $emStr left"
        state.paused -> "Focus Paused · $timeStr"
        else -> "Focus Mode · $timeStr left"
      }
    val subtitle =
      when {
        state.emergencyActive ->
          "Apps unlocked temporarily · Focus (${timeStr}) resumes automatically"
        state.paused && blockedCount > 0 ->
          "Timer paused · $blockedCount ${if (blockedCount == 1) "app stays" else "apps stay"} locked · ${state.subject}"
        state.paused -> "Timer paused · open Focus Mode to resume · ${state.subject}"
        blockedCount > 0 ->
          "Blocking $blockedCount ${if (blockedCount == 1) "app" else "apps"} · ${state.subject}"
        else -> "Manual study timer active · ${state.subject}"
      }

    val openAppIntent =
      Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(EXTRA_OPEN_FOCUS_PAGE, true)
      }
    val openPendingIntent =
      PendingIntent.getActivity(
        this,
        101,
        openAppIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val builder =
      NotificationCompat.Builder(this, CHANNEL_ONGOING)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(title)
        .setContentText(subtitle)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setContentIntent(openPendingIntent)
        .addAction(0, "Open Focus Mode", openPendingIntent)

    if (state.emergencyActive) {
      val resumeIntent =
        Intent(this, FocusBlockerService::class.java).setAction(ACTION_EMERGENCY_RESUME)
      val resumePi =
        PendingIntent.getService(
          this,
          102,
          resumeIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      builder.addAction(0, "Resume Focus Now", resumePi)
    }

    return builder.build()
  }

  private fun postAlertNotification(title: String, body: String) {
    if (!InstalledAppsProvider.hasNotificationPermission(this)) return
    val openAppIntent =
      Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(EXTRA_OPEN_FOCUS_PAGE, true)
      }
    val pi =
      PendingIntent.getActivity(
        this,
        104,
        openAppIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val notif =
      NotificationCompat.Builder(this, CHANNEL_ALERTS)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(pi)
        .build()
    nm.notify(NOTIF_ID_ALERT, notif)
  }

  private fun postBlockedFallbackNotification(
    blockedAppName: String,
    leftSec: Int,
    shieldIntent: Intent,
  ) {
    if (!InstalledAppsProvider.hasNotificationPermission(this)) return
    val pi =
      PendingIntent.getActivity(
        this,
        105,
        shieldIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val notif =
      NotificationCompat.Builder(this, CHANNEL_ALERTS)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("$blockedAppName is blocked")
        .setContentText("Focus Mode active (${formatTimer(leftSec)} left). Enable 'Display over other apps' for instant full-screen blocking.")
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(pi)
        .build()
    nm.notify(NOTIF_ID_BLOCKED, notif)
  }

  private fun ensureNotificationChannels() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val ongoing =
      NotificationChannel(
          CHANNEL_ONGOING,
          "Focus Mode Timer",
          NotificationManager.IMPORTANCE_LOW,
        )
        .apply {
          description = "Shows the live countdown and blocked app status while Focus Mode is active"
          setShowBadge(false)
        }
    val alerts =
      NotificationChannel(
          CHANNEL_ALERTS,
          "Focus Mode Alerts",
          NotificationManager.IMPORTANCE_HIGH,
        )
        .apply {
          description = "Notifies when focus timers finish, emergency unlocks end, or a blocked app is opened"
        }
    nm.createNotificationChannel(ongoing)
    nm.createNotificationChannel(alerts)
  }

  private fun broadcastState(state: FocusTimerState) {
    val blockedCount = FocusPrefs.getBlockedPackages(this).size
    val emUsed = FocusPrefs.getEmergencyUsedToday(this)
    val emRem = FocusPrefs.getEmergencyRemainingToday(this)
    val broadcast =
      Intent(ACTION_FOCUS_STATE_CHANGED).apply {
        setPackage(packageName)
        putExtra(
          EXTRA_STATE_JSON,
          state.toJson(blockedCount, emUsed, emRem).toString(),
        )
      }
    sendBroadcast(broadcast)
  }

  private fun stopSelfCleanly() {
    handler.removeCallbacks(monitorRunnable)
    overlayController?.hide()
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  companion object {
    const val ACTION_START = "com.example.focus.ACTION_START"
    const val ACTION_PAUSE = "com.example.focus.ACTION_PAUSE"
    const val ACTION_RESUME = "com.example.focus.ACTION_RESUME"
    const val ACTION_EMERGENCY_START = "com.example.focus.ACTION_EMERGENCY_START"
    const val ACTION_EMERGENCY_RESUME = "com.example.focus.ACTION_EMERGENCY_RESUME"
    const val ACTION_STOP = "com.example.focus.ACTION_STOP"
    const val ACTION_REFRESH = "com.example.focus.ACTION_REFRESH"
    const val ACTION_FOCUS_STATE_CHANGED = "com.example.focus.ACTION_STATE_CHANGED"

    const val EXTRA_FOCUS_MIN = "extra_focus_min"
    const val EXTRA_BREAK_MIN = "extra_break_min"
    const val EXTRA_SUBJECT = "extra_subject"
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_MODE = "extra_mode"
    const val EXTRA_LOG_PARTIAL = "extra_log_partial"
    const val EXTRA_STATE_JSON = "extra_state_json"
    const val EXTRA_OPEN_FOCUS_PAGE = "extra_open_focus_page"

    private const val CHANNEL_ONGOING = "ssc_focus_timer_channel"
    private const val CHANNEL_ALERTS = "ssc_focus_alerts_channel"
    private const val NOTIF_ID_ONGOING = 4401
    private const val NOTIF_ID_ALERT = 4402
    private const val NOTIF_ID_BLOCKED = 4403
    private const val POLL_INTERVAL_MS = 250L
    private const val IDLE_SCREEN_OFF_POLL_MS = 2000L
    private const val EVENT_WINDOW_MS = 120_000L
    private const val DISMISS_GRACE_MS = 700L
    private const val HOME_KICK_COOLDOWN_MS = 800L
    private const val SHIELD_DEBOUNCE_MS = 1200L

    fun formatTimer(totalSeconds: Int): String {
      val s = totalSeconds.coerceAtLeast(0)
      val h = s / 3600
      val m = (s % 3600) / 60
      val r = s % 60
      return if (h > 0) String.format("%d:%02d:%02d", h, m, r)
      else String.format("%02d:%02d", m, r)
    }

    fun startFocus(
      context: Context,
      focusMin: Int,
      breakMin: Int = 0,
      subject: String,
      taskId: String,
      mode: String = "focus",
    ) {
      val intent =
        Intent(context, FocusBlockerService::class.java).apply {
          action = ACTION_START
          putExtra(EXTRA_FOCUS_MIN, focusMin)
          putExtra(EXTRA_BREAK_MIN, breakMin)
          putExtra(EXTRA_SUBJECT, subject)
          putExtra(EXTRA_TASK_ID, taskId)
          putExtra(EXTRA_MODE, mode)
        }
      ContextCompat.startForegroundService(context, intent)
    }

    fun sendControlAction(context: Context, action: String, logPartial: Boolean = true) {
      val intent =
        Intent(context, FocusBlockerService::class.java).apply {
          this.action = action
          putExtra(EXTRA_LOG_PARTIAL, logPartial)
        }
      if (
        action == ACTION_STOP ||
          action == ACTION_PAUSE ||
          action == ACTION_RESUME ||
          action == ACTION_EMERGENCY_START ||
          action == ACTION_EMERGENCY_RESUME ||
          action == ACTION_REFRESH
      ) {
        val state = FocusPrefs.loadTimerState(context)
        if (!state.active && action != ACTION_STOP) return
        runCatching { context.startService(intent) }
          .onFailure {
            if (state.active) {
              runCatching { ContextCompat.startForegroundService(context, intent) }
            }
          }
      }
    }
  }
}
