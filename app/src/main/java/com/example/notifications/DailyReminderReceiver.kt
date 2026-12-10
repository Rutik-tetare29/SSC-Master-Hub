package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.focus.FocusBlockerService
import com.example.focus.FocusPrefs

class DailyReminderReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return

    when (action) {
      Intent.ACTION_BOOT_COMPLETED,
      Intent.ACTION_MY_PACKAGE_REPLACED,
      Intent.ACTION_TIME_CHANGED,
      Intent.ACTION_TIMEZONE_CHANGED -> {
        DailyReminderScheduler.rescheduleAll(context)
        val focusState = FocusPrefs.loadTimerState(context)
        if (focusState.active) {
          FocusBlockerService.sendControlAction(context, FocusBlockerService.ACTION_REFRESH)
        }
      }

      DailyReminderScheduler.ACTION_REMINDER_MORNING -> {
        val snap = ReminderPrefs.load(context)
        if (snap.config.enabled && snap.config.morning) {
          val goalHrs = String.format("%.1f", snap.dailyGoalMin / 60.0)
          val body =
            when {
              snap.todayPendingCount > 0 ->
                "You have ${snap.todayPendingCount} study task${if (snap.todayPendingCount == 1) "" else "s"} planned today. Daily goal: ${goalHrs}h — open your planner to begin!"
              else ->
                "Start strong today! Set your SSC study tasks for your ${goalHrs}h daily goal."
            }
          DailyReminderScheduler.postNotification(
            context = context,
            notifId = DailyReminderScheduler.NOTIF_ID_MORNING,
            title = "Morning SSC Study Plan",
            body = body,
            route = "planner",
          )
        }
        DailyReminderScheduler.scheduleSingleDaily(context, action)
      }

      DailyReminderScheduler.ACTION_REMINDER_REVISION -> {
        val snap = ReminderPrefs.load(context)
        if (snap.config.enabled && snap.config.rev) {
          val title =
            if (snap.dueRevisionCount > 0) {
              "${snap.dueRevisionCount} Revision Topic${if (snap.dueRevisionCount == 1) "" else "s"} Due"
            } else if (snap.overdueTaskCount > 0) {
              "${snap.overdueTaskCount} Overdue Task${if (snap.overdueTaskCount == 1) "" else "s"} Waiting"
            } else {
              "Mid-Day Revision Check-In"
            }
          val body =
            when {
              snap.dueRevisionCount > 0 && snap.overdueTaskCount > 0 ->
                "Clear ${snap.dueRevisionCount} spaced revision item(s) and ${snap.overdueTaskCount} overdue task(s) to stay on track."
              snap.dueRevisionCount > 0 ->
                "Quick 15-minute spaced revision locks concepts into long-term memory for SSC."
              snap.overdueTaskCount > 0 ->
                "Wrap up or reschedule your ${snap.overdueTaskCount} overdue study task(s)."
              else ->
                "Take 15 minutes to review your weak topics or formulas in SSC Master Hub."
            }
          val route = if (snap.dueRevisionCount > 0) "revision" else "planner"
          DailyReminderScheduler.postNotification(
            context = context,
            notifId = DailyReminderScheduler.NOTIF_ID_REVISION,
            title = title,
            body = body,
            route = route,
          )
        }
        DailyReminderScheduler.scheduleSingleDaily(context, action)
      }

      DailyReminderScheduler.ACTION_REMINDER_EVENING -> {
        val snap = ReminderPrefs.load(context)
        if (snap.config.enabled && snap.config.evening) {
          val remMin = (snap.dailyGoalMin - snap.todayMinutesLogged).coerceAtLeast(0)
          val body =
            when {
              snap.todayMinutesLogged >= snap.dailyGoalMin ->
                "Daily goal crushed (${snap.todayMinutesLogged} min logged)! Review your planner and prep tomorrow's tasks."
              snap.todayPendingCount > 0 ->
                "${snap.todayPendingCount} task${if (snap.todayPendingCount == 1) "" else "s"} still pending (${remMin}m left for today's goal). Keep your ${snap.streakDays}-day streak alive!"
              else ->
                "Log today's study minutes (${snap.todayMinutesLogged}/${snap.dailyGoalMin}m) and check off finished syllabus topics."
            }
          DailyReminderScheduler.postNotification(
            context = context,
            notifId = DailyReminderScheduler.NOTIF_ID_EVENING,
            title = "Evening Wrap-Up & Streak Check",
            body = body,
            route = "planner",
          )
        }
        DailyReminderScheduler.scheduleSingleDaily(context, action)
      }

      DailyReminderScheduler.ACTION_TASK_ALARM -> {
        val taskId = intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_ID).orEmpty()
        val title =
          intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_TITLE)?.trim().orEmpty()
            .ifEmpty { "Scheduled Study Task" }
        val subject =
          intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_SUBJECT)?.trim().orEmpty()
            .ifEmpty { "SSC Study" }
        val subjectKey =
          intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_SUBJECT_KEY)?.trim().orEmpty()
            .ifEmpty { "qa" }
        val start = intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_START).orEmpty()
        val end = intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_END).orEmpty()
        val dur = intent.getIntExtra(DailyReminderScheduler.EXTRA_TASK_DURATION, 45).coerceIn(5, 360)
        val ringAlarm = intent.getBooleanExtra(DailyReminderScheduler.EXTRA_TASK_ALARM, true)
        val autoFocus = intent.getBooleanExtra(DailyReminderScheduler.EXTRA_TASK_AUTO_FOCUS, false)

        var autoFocusStarted = false
        if (autoFocus) {
          val currentFocus = FocusPrefs.loadTimerState(context)
          if (currentFocus.active) {
            autoFocusStarted = true
          } else {
            autoFocusStarted =
              runCatching {
                  FocusBlockerService.startFocus(
                    context = context,
                    focusMin = dur,
                    breakMin = 0,
                    subject = subject,
                    taskId = taskId,
                    mode = "focus",
                  )
                  true
                }
                .getOrDefault(false)
          }

          if (!ringAlarm) {
            val slot = if (start.isNotEmpty() && end.isNotEmpty()) "$start–$end" else start
            val body =
              if (autoFocusStarted) {
                "$title ($subject${if (slot.isNotEmpty()) " · $slot" else ""}). Focus Mode (${dur}m) is now active and selected apps are blocked."
              } else {
                "$title ($subject). Tap to start your ${dur}m scheduled Focus Mode."
              }
            DailyReminderScheduler.postNotification(
              context = context,
              notifId = DailyReminderScheduler.NOTIF_ID_AUTO_FOCUS,
              title = if (autoFocusStarted) "Focus Mode Auto-Started (${dur}m)" else "Scheduled Study Session Ready",
              body = body,
              route = "focus",
            )
          }
        }

        if (ringAlarm) {
          runCatching {
            TaskAlarmService.startRinging(
              context = context,
              taskId = taskId,
              title = title,
              subject = subject,
              subjectKey = subjectKey,
              start = start,
              end = end,
              durationMin = dur,
              autoFocusStarted = autoFocusStarted,
            )
          }
        }

        // Re-arm upcoming repeating schedule alarms for subsequent days
        DailyReminderScheduler.rescheduleAll(context)
      }

      DailyReminderScheduler.ACTION_REMINDER_TASK -> {
        val snap = ReminderPrefs.load(context)
        if (snap.config.enabled && snap.config.tasks) {
          val taskId = intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_ID).orEmpty()
          val title =
            intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_TITLE)?.trim().orEmpty()
              .ifEmpty { "Scheduled Study Task" }
          val subject =
            intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_SUBJECT)?.trim().orEmpty()
              .ifEmpty { "Study" }
          val start = intent.getStringExtra(DailyReminderScheduler.EXTRA_TASK_START).orEmpty()
          val dur = intent.getIntExtra(DailyReminderScheduler.EXTRA_TASK_DURATION, 45)
          val leadNote =
            if (snap.config.leadMin > 0) "Starts at $start (in ${snap.config.leadMin} min)"
            else "Starting now ($start)"
          val notifId =
            DailyReminderScheduler.NOTIF_ID_TASK_BASE + (taskId.hashCode() and 0xFF)
          DailyReminderScheduler.postNotification(
            context = context,
            notifId = notifId,
            title = "Task Reminder: $title",
            body = "$subject · $leadNote · ${dur} min planned. Tap to open Daily Planner.",
            route = "planner",
          )
        }
      }
    }
  }
}
