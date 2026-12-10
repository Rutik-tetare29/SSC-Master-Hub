package com.example.notifications

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DailyReminderSchedulerTest {

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
  }

  @Test
  fun reminderPrefs_savesAndReloadsFullSnapshot() {
    val json =
      """
      {
        "config": {
          "enabled": true,
          "morning": true,
          "morningTime": "06:45",
          "tasks": true,
          "leadMin": 15,
          "rev": true,
          "revTime": "15:30",
          "evening": false,
          "eveningTime": "21:00"
        },
        "tasks": [
          {"id": "t1", "title": "Algebra Drill", "subject": "Quant", "date": "2026-12-15", "start": "09:30", "durationMin": 60}
        ],
        "todayPendingCount": 4,
        "todayMinutesLogged": 120,
        "dailyGoalMin": 300,
        "dueRevisionCount": 3,
        "overdueTaskCount": 1,
        "streakDays": 7
      }
      """.trimIndent()

    val saved = ReminderPrefs.saveFromJson(context, json)
    assertTrue(saved.config.enabled)
    assertEquals("06:45", saved.config.morningTime)
    assertEquals(15, saved.config.leadMin)
    assertFalse(saved.config.evening)
    assertEquals(1, saved.tasks.size)
    assertEquals("Algebra Drill", saved.tasks[0].title)

    val loaded = ReminderPrefs.load(context)
    assertEquals("15:30", loaded.config.revTime)
    assertEquals(4, loaded.todayPendingCount)
    assertEquals(3, loaded.dueRevisionCount)
    assertEquals(7, loaded.streakDays)
  }

  @Test
  fun computeNextDailyTriggerMillis_schedulesSameDayIfFuture_elseTomorrow() {
    val cal =
      Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 10, 8, 0, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val now = cal.timeInMillis

    // 14:00 is still ahead today -> same day
    val revTrigger = DailyReminderScheduler.computeNextDailyTriggerMillis(14, 0, now)
    val revCal = Calendar.getInstance().apply { timeInMillis = revTrigger }
    assertEquals(10, revCal.get(Calendar.DAY_OF_MONTH))
    assertEquals(14, revCal.get(Calendar.HOUR_OF_DAY))
    assertEquals(0, revCal.get(Calendar.MINUTE))

    // 07:00 already passed -> next day
    val morningTrigger = DailyReminderScheduler.computeNextDailyTriggerMillis(7, 0, now)
    val morningCal = Calendar.getInstance().apply { timeInMillis = morningTrigger }
    assertEquals(11, morningCal.get(Calendar.DAY_OF_MONTH))
    assertEquals(7, morningCal.get(Calendar.HOUR_OF_DAY))
    assertEquals(0, morningCal.get(Calendar.MINUTE))
  }

  @Test
  fun computeTaskTriggerMillis_appliesLeadTimeAndRejectsInvalidInput() {
    val trigger = DailyReminderScheduler.computeTaskTriggerMillis("2026-12-15", "09:30", 10)
    assertNotNull(trigger)
    val cal = Calendar.getInstance().apply { timeInMillis = trigger!! }
    assertEquals(2026, cal.get(Calendar.YEAR))
    assertEquals(Calendar.DECEMBER, cal.get(Calendar.MONTH))
    assertEquals(15, cal.get(Calendar.DAY_OF_MONTH))
    assertEquals(9, cal.get(Calendar.HOUR_OF_DAY))
    assertEquals(20, cal.get(Calendar.MINUTE))

    assertNull(DailyReminderScheduler.computeTaskTriggerMillis("bad-date", "09:30", 10))
    assertNull(DailyReminderScheduler.computeTaskTriggerMillis("2026-12-15", "99:99", 10))
  }

  @Test
  fun reminderPrefs_parsesTaskAlarmFieldsAndDefaultsAlarmTrue() {
    val json =
      """
      {
        "config": {"enabled": true},
        "tasks": [
          {"id": "a1", "title": "Percentage Drill", "subject": "Quant", "subjectKey": "qa", "date": "2099-05-10", "start": "07:00", "end": "08:00", "durationMin": 60, "alarm": true, "autoFocus": true},
          {"id": "a2", "title": "Vocab Review", "subject": "English", "subjectKey": "eng", "date": "2099-05-10", "start": "09:30", "end": "10:15", "durationMin": 45, "alarm": false, "autoFocus": false},
          {"id": "a3", "title": "Legacy Task", "subject": "GK", "date": "2099-05-10", "start": "11:00", "durationMin": 30},
          {"id": "a4", "title": "Silent Auto Focus", "subject": "Reasoning", "subjectKey": "reason", "date": "2099-05-10", "start": "14:00", "end": "15:00", "durationMin": 60, "alarm": false, "autoFocus": true}
        ],
        "autoPlan": false
      }
      """.trimIndent()

    val saved = ReminderPrefs.saveFromJson(context, json)
    assertEquals(4, saved.tasks.size)
    assertEquals("qa", saved.tasks[0].subjectKey)
    assertEquals("08:00", saved.tasks[0].end)
    assertTrue(saved.tasks[0].alarm)
    assertTrue(saved.tasks[0].autoFocus)
    assertFalse(saved.tasks[1].alarm)
    assertFalse(saved.tasks[1].autoFocus)
    assertTrue(saved.tasks[2].alarm)
    assertTrue(saved.tasks[2].autoFocus)
    assertFalse(saved.tasks[3].alarm)
    assertTrue(saved.tasks[3].autoFocus)

    DailyReminderScheduler.rescheduleAll(context)
    // a1 (alarm+autoFocus), a3 (default true), and a4 (autoFocus only) -> 3 triggers armed
    assertEquals(3, ReminderPrefs.getLastScheduledAlarmCount(context))
  }

  @Test
  fun buildEffectiveUpcomingTasks_repeatsDailyScheduleForFutureDays() {
    val json =
      """
      {
        "config": {"enabled": true},
        "tasks": [
          {"id": "t1", "title": "Today Quant", "subject": "Quant", "subjectKey": "qa", "date": "2026-12-10", "start": "07:00", "end": "08:00", "durationMin": 60, "alarm": true, "autoFocus": true}
        ],
        "autoPlan": true,
        "dailySchedule": [
          {"id": "s1", "subject": "Quant", "subjectKey": "qa", "start": "07:00", "end": "08:00", "durationMin": 60, "alarm": true, "autoFocus": true},
          {"id": "s2", "subject": "English", "subjectKey": "eng", "start": "18:00", "end": "19:00", "durationMin": 60, "alarm": true, "autoFocus": true}
        ]
      }
      """.trimIndent()

    val snap = ReminderPrefs.saveFromJson(context, json)
    assertEquals(2, snap.dailySchedule.size)

    val cal =
      Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 10, 8, 0, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val effective = DailyReminderScheduler.buildEffectiveUpcomingTasks(snap, cal.timeInMillis)
    // 1 explicit task for Dec 10 + 2 slots * 3 synthesized future days (Dec 11, 12, 13) = 7
    assertEquals(7, effective.size)
    assertTrue(effective.any { it.date == "2026-12-11" && it.start == "07:00" && it.autoFocus })
    assertTrue(effective.any { it.date == "2026-12-11" && it.start == "18:00" && it.autoFocus })
  }
}
