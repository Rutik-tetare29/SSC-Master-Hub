package com.example.notifications

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.focus.InstalledAppsProvider
import java.util.Calendar

object DailyReminderScheduler {
  const val CHANNEL_DAILY_REMINDERS = "ssc_daily_reminders_channel"

  const val ACTION_REMINDER_MORNING = "com.example.notifications.ACTION_REMINDER_MORNING"
  const val ACTION_REMINDER_REVISION = "com.example.notifications.ACTION_REMINDER_REVISION"
  const val ACTION_REMINDER_EVENING = "com.example.notifications.ACTION_REMINDER_EVENING"
  const val ACTION_REMINDER_TASK = "com.example.notifications.ACTION_REMINDER_TASK"
  const val ACTION_TASK_ALARM = "com.example.notifications.ACTION_TASK_ALARM"

  const val EXTRA_TASK_ID = "extra_task_id"
  const val EXTRA_TASK_TITLE = "extra_task_title"
  const val EXTRA_TASK_SUBJECT = "extra_task_subject"
  const val EXTRA_TASK_SUBJECT_KEY = "extra_task_subject_key"
  const val EXTRA_TASK_START = "extra_task_start"
  const val EXTRA_TASK_END = "extra_task_end"
  const val EXTRA_TASK_DURATION = "extra_task_duration"
  const val EXTRA_TASK_ALARM = "extra_task_alarm"
  const val EXTRA_TASK_AUTO_FOCUS = "extra_task_auto_focus"
  const val EXTRA_OPEN_ROUTE = "extra_open_route"

  private const val REQ_MORNING = 5101
  private const val REQ_REVISION = 5102
  private const val REQ_EVENING = 5103
  private const val REQ_TASK_BASE = 5200
  private const val REQ_TASK_ALARM_BASE = 6200
  private const val REQ_TASK_SNOOZE = 6299
  private const val MAX_SCHEDULED_TASKS = 25

  const val NOTIF_ID_MORNING = 5301
  const val NOTIF_ID_REVISION = 5302
  const val NOTIF_ID_EVENING = 5303
  const val NOTIF_ID_TEST = 5304
  const val NOTIF_ID_AUTO_FOCUS = 5305
  const val NOTIF_ID_TASK_BASE = 5400

  fun ensureChannel(context: Context) {
    TaskAlarmService.ensureAlarmChannel(context)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val channel =
      NotificationChannel(
          CHANNEL_DAILY_REMINDERS,
          "Daily Study & Task Reminders",
          NotificationManager.IMPORTANCE_HIGH,
        )
        .apply {
          description =
            "Daily study plan nudges, spaced revision check-ins, streak savers, and pre-task reminders"
        }
    nm.createNotificationChannel(channel)
  }

  /**
   * Combines explicit upcoming tasks with synthesized future days from the repeating daily schedule
   * (for tomorrow + next 2 days) when those dates don't already have explicit tasks, so repeating
   * alarms and automatic Focus Mode continue firing reliably even if the app isn't opened first.
   */
  fun buildEffectiveUpcomingTasks(
    snapshot: ReminderSnapshot,
    nowMillis: Long = System.currentTimeMillis(),
  ): List<ScheduledTaskItem> {
    val result = snapshot.tasks.toMutableList()
    if (!snapshot.autoPlan || snapshot.dailySchedule.isEmpty()) return result

    val explicitDates = snapshot.tasks.map { it.date }.toSet()
    for (dayOffset in 1..3) {
      val cal =
        Calendar.getInstance().apply {
          timeInMillis = nowMillis
          add(Calendar.DAY_OF_YEAR, dayOffset)
        }
      val ymd =
        String.format(
          "%04d-%02d-%02d",
          cal.get(Calendar.YEAR),
          cal.get(Calendar.MONTH) + 1,
          cal.get(Calendar.DAY_OF_MONTH),
        )
      if (ymd in explicitDates) continue

      snapshot.dailySchedule.forEach { slot ->
        result.add(
          ScheduledTaskItem(
            id = "sched_${ymd}_${slot.id}",
            title = "${slot.subject}: Scheduled Study Session",
            subject = slot.subject,
            subjectKey = slot.subjectKey,
            date = ymd,
            start = slot.start,
            end = slot.end,
            durationMin = slot.durationMin,
            alarm = slot.alarm,
            autoFocus = slot.autoFocus,
          )
        )
      }
    }
    return result
  }

  fun rescheduleAll(context: Context, nowMillis: Long = System.currentTimeMillis()) {
    ensureChannel(context)
    val appCtx = context.applicationContext
    val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

    cancelAllAlarms(appCtx, alarmManager)

    val snapshot = ReminderPrefs.load(appCtx)
    val cfg = snapshot.config
    val effectiveTasks = buildEffectiveUpcomingTasks(snapshot, nowMillis)

    // 1) Schedule exact Start-Time ALARMS & AUTO-FOCUS triggers for every upcoming pending task
    if (effectiveTasks.isNotEmpty()) {
      val alarmTasks =
        effectiveTasks
          .filter { it.alarm || it.autoFocus }
          .mapNotNull { task ->
            val triggerAt = computeTaskTriggerMillis(task.date, task.start, leadMin = 0)
            if (triggerAt != null && triggerAt > nowMillis + 2_000L) {
              task to triggerAt
            } else {
              null
            }
          }
          .sortedBy { it.second }
          .take(MAX_SCHEDULED_TASKS)

      alarmTasks.forEachIndexed { idx, (task, triggerAt) ->
        val intent =
          Intent(appCtx, DailyReminderReceiver::class.java).apply {
            action = ACTION_TASK_ALARM
            putExtra(EXTRA_TASK_ID, task.id)
            putExtra(EXTRA_TASK_TITLE, task.title)
            putExtra(EXTRA_TASK_SUBJECT, task.subject)
            putExtra(EXTRA_TASK_SUBJECT_KEY, task.subjectKey)
            putExtra(EXTRA_TASK_START, task.start)
            putExtra(EXTRA_TASK_END, task.end)
            putExtra(EXTRA_TASK_DURATION, task.durationMin)
            putExtra(EXTRA_TASK_ALARM, task.alarm)
            putExtra(EXTRA_TASK_AUTO_FOCUS, task.autoFocus)
          }
        val pi =
          PendingIntent.getBroadcast(
            appCtx,
            REQ_TASK_ALARM_BASE + idx,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        scheduleAlarmClock(appCtx, alarmManager, triggerAt, pi)
      }
      ReminderPrefs.setLastScheduledAlarmCount(appCtx, alarmTasks.size)
    }

    if (!cfg.enabled) return

    // 2) Schedule daily morning / revision / evening notification nudges
    if (cfg.morning) {
      val (h, m) = ReminderPrefs.parseTimeHm(cfg.morningTime, 7, 0)
      val triggerAt = computeNextDailyTriggerMillis(h, m, nowMillis)
      scheduleAlarm(
        alarmManager = alarmManager,
        triggerAtMillis = triggerAt,
        pendingIntent = buildReceiverPendingIntent(appCtx, REQ_MORNING, ACTION_REMINDER_MORNING),
      )
    }

    if (cfg.rev) {
      val (h, m) = ReminderPrefs.parseTimeHm(cfg.revTime, 14, 0)
      val triggerAt = computeNextDailyTriggerMillis(h, m, nowMillis)
      scheduleAlarm(
        alarmManager = alarmManager,
        triggerAtMillis = triggerAt,
        pendingIntent = buildReceiverPendingIntent(appCtx, REQ_REVISION, ACTION_REMINDER_REVISION),
      )
    }

    if (cfg.evening) {
      val (h, m) = ReminderPrefs.parseTimeHm(cfg.eveningTime, 20, 30)
      val triggerAt = computeNextDailyTriggerMillis(h, m, nowMillis)
      scheduleAlarm(
        alarmManager = alarmManager,
        triggerAtMillis = triggerAt,
        pendingIntent = buildReceiverPendingIntent(appCtx, REQ_EVENING, ACTION_REMINDER_EVENING),
      )
    }

    // 3) Schedule gentle pre-task lead reminders (if leadMin > 0, or if task alarm & autoFocus are off)
    if (cfg.tasks && effectiveTasks.isNotEmpty()) {
      val upcoming =
        effectiveTasks
          .filter { cfg.leadMin > 0 || (!it.alarm && !it.autoFocus) }
          .mapNotNull { task ->
            val triggerAt = computeTaskTriggerMillis(task.date, task.start, cfg.leadMin)
            if (triggerAt != null && triggerAt > nowMillis + 5_000L) {
              task to triggerAt
            } else {
              null
            }
          }
          .sortedBy { it.second }
          .take(MAX_SCHEDULED_TASKS)

      upcoming.forEachIndexed { idx, (task, triggerAt) ->
        val intent =
          Intent(appCtx, DailyReminderReceiver::class.java).apply {
            action = ACTION_REMINDER_TASK
            putExtra(EXTRA_TASK_ID, task.id)
            putExtra(EXTRA_TASK_TITLE, task.title)
            putExtra(EXTRA_TASK_SUBJECT, task.subject)
            putExtra(EXTRA_TASK_START, task.start)
            putExtra(EXTRA_TASK_DURATION, task.durationMin)
          }
        val pi =
          PendingIntent.getBroadcast(
            appCtx,
            REQ_TASK_BASE + idx,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        scheduleAlarm(alarmManager, triggerAt, pi)
      }
      ReminderPrefs.setLastScheduledTaskCount(appCtx, upcoming.size)
    }
  }

  fun scheduleSnoozeAlarm(
    context: Context,
    taskId: String,
    title: String,
    subject: String,
    subjectKey: String,
    start: String,
    end: String,
    durationMin: Int,
    snoozeMinutes: Int = TaskAlarmService.SNOOZE_MINUTES,
    nowMillis: Long = System.currentTimeMillis(),
  ) {
    ensureChannel(context)
    val appCtx = context.applicationContext
    val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val triggerAt = nowMillis + snoozeMinutes.coerceIn(1, 30) * 60_000L
    val intent =
      Intent(appCtx, DailyReminderReceiver::class.java).apply {
        action = ACTION_TASK_ALARM
        putExtra(EXTRA_TASK_ID, taskId)
        putExtra(EXTRA_TASK_TITLE, "$title (Snoozed)")
        putExtra(EXTRA_TASK_SUBJECT, subject)
        putExtra(EXTRA_TASK_SUBJECT_KEY, subjectKey)
        putExtra(EXTRA_TASK_START, start)
        putExtra(EXTRA_TASK_END, end)
        putExtra(EXTRA_TASK_DURATION, durationMin)
        putExtra(EXTRA_TASK_ALARM, true)
        putExtra(EXTRA_TASK_AUTO_FOCUS, false)
      }
    val pi =
      PendingIntent.getBroadcast(
        appCtx,
        REQ_TASK_SNOOZE,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    scheduleAlarmClock(appCtx, alarmManager, triggerAt, pi)
  }

  fun triggerTestTaskAlarm(context: Context) {
    ensureChannel(context)
    val snap = ReminderPrefs.load(context)
    val sample = snap.tasks.firstOrNull { it.alarm }
    TaskAlarmService.startRinging(
      context = context,
      taskId = sample?.id.orEmpty(),
      title = sample?.title ?: "Quantitative Aptitude: Daily Practice",
      subject = sample?.subject ?: "Quantitative Aptitude",
      subjectKey = sample?.subjectKey ?: "qa",
      start = sample?.start ?: "07:00",
      end = sample?.end ?: "08:00",
      durationMin = sample?.durationMin ?: 45,
      autoFocusStarted = false,
    )
  }

  fun scheduleSingleDaily(
    context: Context,
    action: String,
    nowMillis: Long = System.currentTimeMillis(),
  ) {
    val appCtx = context.applicationContext
    val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val cfg = ReminderPrefs.load(appCtx).config
    if (!cfg.enabled) return

    when (action) {
      ACTION_REMINDER_MORNING ->
        if (cfg.morning) {
          val (h, m) = ReminderPrefs.parseTimeHm(cfg.morningTime, 7, 0)
          scheduleAlarm(
            alarmManager,
            computeNextDailyTriggerMillis(h, m, nowMillis),
            buildReceiverPendingIntent(appCtx, REQ_MORNING, ACTION_REMINDER_MORNING),
          )
        }
      ACTION_REMINDER_REVISION ->
        if (cfg.rev) {
          val (h, m) = ReminderPrefs.parseTimeHm(cfg.revTime, 14, 0)
          scheduleAlarm(
            alarmManager,
            computeNextDailyTriggerMillis(h, m, nowMillis),
            buildReceiverPendingIntent(appCtx, REQ_REVISION, ACTION_REMINDER_REVISION),
          )
        }
      ACTION_REMINDER_EVENING ->
        if (cfg.evening) {
          val (h, m) = ReminderPrefs.parseTimeHm(cfg.eveningTime, 20, 30)
          scheduleAlarm(
            alarmManager,
            computeNextDailyTriggerMillis(h, m, nowMillis),
            buildReceiverPendingIntent(appCtx, REQ_EVENING, ACTION_REMINDER_EVENING),
          )
        }
    }
  }

  fun sendTestNotification(context: Context): Boolean {
    ensureChannel(context)
    if (!InstalledAppsProvider.hasNotificationPermission(context)) return false
    val snap = ReminderPrefs.load(context)
    val alarmCount = snap.tasks.count { it.alarm }
    val autoFocusCount = snap.tasks.count { it.autoFocus }
    val pendingText =
      if (snap.todayPendingCount > 0) {
        "You have ${snap.todayPendingCount} pending task${if (snap.todayPendingCount == 1) "" else "s"} today ($alarmCount alarm${if (alarmCount == 1) "" else "s"}, $autoFocusCount auto-focus armed)."
      } else {
        "Daily study plan, task start alarms, auto-focus schedule, and revision reminders are active."
      }
    postNotification(
      context = context,
      notifId = NOTIF_ID_TEST,
      title = "SSC Master Hub Reminders Active",
      body = pendingText,
      route = "planner",
    )
    return true
  }

  fun postNotification(
    context: Context,
    notifId: Int,
    title: String,
    body: String,
    route: String,
  ) {
    ensureChannel(context)
    if (!InstalledAppsProvider.hasNotificationPermission(context)) return
    val openIntent =
      Intent(context, MainActivity::class.java).apply {
        addFlags(
          Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_SINGLE_TOP or
            Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        putExtra(EXTRA_OPEN_ROUTE, route)
      }
    val pi =
      PendingIntent.getActivity(
        context,
        notifId,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val notif =
      NotificationCompat.Builder(context, CHANNEL_DAILY_REMINDERS)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setContentIntent(pi)
        .build()
    nm.notify(notifId, notif)
  }

  fun computeNextDailyTriggerMillis(
    hour: Int,
    minute: Int,
    nowMillis: Long = System.currentTimeMillis(),
  ): Long {
    val cal =
      Calendar.getInstance().apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
      }
    if (cal.timeInMillis <= nowMillis + 5_000L) {
      cal.add(Calendar.DAY_OF_YEAR, 1)
    }
    return cal.timeInMillis
  }

  fun computeTaskTriggerMillis(dateYmd: String, startHm: String, leadMin: Int): Long? {
    val dateParts = dateYmd.trim().split("-")
    if (dateParts.size != 3) return null
    val year = dateParts[0].toIntOrNull() ?: return null
    val month = dateParts[1].toIntOrNull() ?: return null
    val day = dateParts[2].toIntOrNull() ?: return null
    val (hour, minute) = ReminderPrefs.parseTimeHm(startHm, -1, -1)
    if (hour !in 0..23 || minute !in 0..59 || month !in 1..12 || day !in 1..31) return null

    val cal =
      Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, day)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.MINUTE, -leadMin.coerceIn(0, 60))
      }
    return cal.timeInMillis
  }

  private fun cancelAllAlarms(context: Context, alarmManager: AlarmManager) {
    alarmManager.cancel(buildReceiverPendingIntent(context, REQ_MORNING, ACTION_REMINDER_MORNING))
    alarmManager.cancel(buildReceiverPendingIntent(context, REQ_REVISION, ACTION_REMINDER_REVISION))
    alarmManager.cancel(buildReceiverPendingIntent(context, REQ_EVENING, ACTION_REMINDER_EVENING))

    val prevTaskCount =
      ReminderPrefs.getLastScheduledTaskCount(context).coerceAtLeast(MAX_SCHEDULED_TASKS)
    for (i in 0 until prevTaskCount) {
      val intent = Intent(context, DailyReminderReceiver::class.java).setAction(ACTION_REMINDER_TASK)
      val pi =
        PendingIntent.getBroadcast(
          context,
          REQ_TASK_BASE + i,
          intent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      alarmManager.cancel(pi)
    }
    ReminderPrefs.setLastScheduledTaskCount(context, 0)

    val prevAlarmCount =
      ReminderPrefs.getLastScheduledAlarmCount(context).coerceAtLeast(MAX_SCHEDULED_TASKS)
    for (i in 0 until prevAlarmCount) {
      val intent = Intent(context, DailyReminderReceiver::class.java).setAction(ACTION_TASK_ALARM)
      val pi =
        PendingIntent.getBroadcast(
          context,
          REQ_TASK_ALARM_BASE + i,
          intent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      alarmManager.cancel(pi)
    }
    ReminderPrefs.setLastScheduledAlarmCount(context, 0)
  }

  private fun buildReceiverPendingIntent(
    context: Context,
    requestCode: Int,
    action: String,
  ): PendingIntent {
    val intent = Intent(context, DailyReminderReceiver::class.java).setAction(action)
    return PendingIntent.getBroadcast(
      context,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun scheduleAlarmClock(
    context: Context,
    alarmManager: AlarmManager,
    triggerAtMillis: Long,
    pendingIntent: PendingIntent,
  ) {
    val canExact =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
      } else {
        true
      }
    runCatching {
        if (canExact) {
          val showIntent =
            Intent(context, MainActivity::class.java).apply {
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
              putExtra(EXTRA_OPEN_ROUTE, "planner")
            }
          val showPi =
            PendingIntent.getActivity(
              context,
              6199,
              showIntent,
              PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
          val info = AlarmManager.AlarmClockInfo(triggerAtMillis, showPi)
          alarmManager.setAlarmClock(info, pendingIntent)
        } else {
          alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
      }
      .onFailure {
        runCatching {
          alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
      }
  }

  private fun scheduleAlarm(
    alarmManager: AlarmManager,
    triggerAtMillis: Long,
    pendingIntent: PendingIntent,
  ) {
    val canExact =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
      } else {
        true
      }
    runCatching {
        if (canExact) {
          alarmManager.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            triggerAtMillis,
            pendingIntent,
          )
        } else {
          alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
      }
      .onFailure {
        runCatching {
          alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
      }
  }
}
