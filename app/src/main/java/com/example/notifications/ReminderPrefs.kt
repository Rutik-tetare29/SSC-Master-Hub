package com.example.notifications

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ReminderConfig(
  val enabled: Boolean = true,
  val morning: Boolean = true,
  val morningTime: String = "07:00",
  val tasks: Boolean = true,
  val leadMin: Int = 10,
  val rev: Boolean = true,
  val revTime: String = "14:00",
  val evening: Boolean = true,
  val eveningTime: String = "20:30",
)

data class ScheduledTaskItem(
  val id: String,
  val title: String,
  val subject: String,
  val subjectKey: String = "qa",
  val date: String,
  val start: String,
  val end: String = "",
  val durationMin: Int,
  val alarm: Boolean = true,
  val autoFocus: Boolean = true,
)

data class DailyScheduleSlot(
  val id: String,
  val subject: String,
  val subjectKey: String = "qa",
  val start: String,
  val end: String = "",
  val durationMin: Int = 45,
  val alarm: Boolean = true,
  val autoFocus: Boolean = true,
)

data class ReminderSnapshot(
  val config: ReminderConfig = ReminderConfig(),
  val tasks: List<ScheduledTaskItem> = emptyList(),
  val autoPlan: Boolean = true,
  val dailySchedule: List<DailyScheduleSlot> = emptyList(),
  val todayPendingCount: Int = 0,
  val todayMinutesLogged: Int = 0,
  val dailyGoalMin: Int = 360,
  val dueRevisionCount: Int = 0,
  val overdueTaskCount: Int = 0,
  val streakDays: Int = 0,
)

object ReminderPrefs {
  private const val PREFS_NAME = "ssc_daily_reminders_prefs"
  private const val KEY_PAYLOAD = "reminder_payload_json"
  private const val KEY_LAST_TASK_COUNT = "last_scheduled_task_count"
  private const val KEY_LAST_ALARM_COUNT = "last_scheduled_alarm_count"

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  @Synchronized
  fun saveFromJson(context: Context, payloadJson: String): ReminderSnapshot {
    val parsed = parseSnapshot(payloadJson)
    prefs(context).edit().putString(KEY_PAYLOAD, serializeSnapshot(parsed).toString()).apply()
    return parsed
  }

  @Synchronized
  fun load(context: Context): ReminderSnapshot {
    val raw = prefs(context).getString(KEY_PAYLOAD, null) ?: return ReminderSnapshot()
    return parseSnapshot(raw)
  }

  @Synchronized
  fun getLastScheduledTaskCount(context: Context): Int =
    prefs(context).getInt(KEY_LAST_TASK_COUNT, 0).coerceIn(0, 50)

  @Synchronized
  fun setLastScheduledTaskCount(context: Context, count: Int) {
    prefs(context).edit().putInt(KEY_LAST_TASK_COUNT, count.coerceIn(0, 50)).apply()
  }

  @Synchronized
  fun getLastScheduledAlarmCount(context: Context): Int =
    prefs(context).getInt(KEY_LAST_ALARM_COUNT, 0).coerceIn(0, 50)

  @Synchronized
  fun setLastScheduledAlarmCount(context: Context, count: Int) {
    prefs(context).edit().putInt(KEY_LAST_ALARM_COUNT, count.coerceIn(0, 50)).apply()
  }

  fun parseTimeHm(raw: String?, fallbackHour: Int, fallbackMin: Int): Pair<Int, Int> {
    if (raw.isNullOrBlank()) return fallbackHour to fallbackMin
    val parts = raw.trim().split(":")
    if (parts.size != 2) return fallbackHour to fallbackMin
    val h = parts[0].toIntOrNull() ?: return fallbackHour to fallbackMin
    val m = parts[1].toIntOrNull() ?: return fallbackHour to fallbackMin
    if (h !in 0..23 || m !in 0..59) return fallbackHour to fallbackMin
    return h to m
  }

  fun parseSnapshot(raw: String): ReminderSnapshot {
    val obj = runCatching { JSONObject(raw) }.getOrElse { return ReminderSnapshot() }
    val cfgObj = obj.optJSONObject("config") ?: obj
    val config =
      ReminderConfig(
        enabled = cfgObj.optBoolean("enabled", true),
        morning = cfgObj.optBoolean("morning", true),
        morningTime = sanitizeTime(cfgObj.optString("morningTime", "07:00"), "07:00"),
        tasks = cfgObj.optBoolean("tasks", true),
        leadMin = cfgObj.optInt("leadMin", 10).coerceIn(0, 60),
        rev = cfgObj.optBoolean("rev", true),
        revTime = sanitizeTime(cfgObj.optString("revTime", "14:00"), "14:00"),
        evening = cfgObj.optBoolean("evening", true),
        eveningTime = sanitizeTime(cfgObj.optString("eveningTime", "20:30"), "20:30"),
      )

    val taskList = mutableListOf<ScheduledTaskItem>()
    val arr = obj.optJSONArray("tasks")
    if (arr != null) {
      for (i in 0 until arr.length().coerceAtMost(40)) {
        val t = arr.optJSONObject(i) ?: continue
        val title = t.optString("title", "").trim()
        val date = t.optString("date", "").trim()
        val start = t.optString("start", "").trim()
        if (title.isEmpty() || date.length != 10 || !start.contains(":")) continue
        taskList.add(
          ScheduledTaskItem(
            id = t.optString("id", "task_$i").ifBlank { "task_$i" },
            title = title,
            subject = t.optString("subject", "General").ifBlank { "General" },
            subjectKey = t.optString("subjectKey", "qa").ifBlank { "qa" },
            date = date,
            start = start,
            end = t.optString("end", "").trim(),
            durationMin = t.optInt("durationMin", 45).coerceIn(5, 600),
            alarm = t.optBoolean("alarm", true),
            autoFocus = t.optBoolean("autoFocus", true),
          )
        )
      }
    }

    val scheduleList = mutableListOf<DailyScheduleSlot>()
    val schedArr = obj.optJSONArray("dailySchedule")
    if (schedArr != null) {
      for (i in 0 until schedArr.length().coerceAtMost(20)) {
        val s = schedArr.optJSONObject(i) ?: continue
        val start = s.optString("start", "").trim()
        if (!start.contains(":")) continue
        scheduleList.add(
          DailyScheduleSlot(
            id = s.optString("id", "slot_$i").ifBlank { "slot_$i" },
            subject = s.optString("subject", "SSC Study").ifBlank { "SSC Study" },
            subjectKey = s.optString("subjectKey", "qa").ifBlank { "qa" },
            start = sanitizeTime(start, "07:00"),
            end = s.optString("end", "").trim(),
            durationMin = s.optInt("durationMin", 45).coerceIn(5, 360),
            alarm = s.optBoolean("alarm", true),
            autoFocus = s.optBoolean("autoFocus", true),
          )
        )
      }
    }

    return ReminderSnapshot(
      config = config,
      tasks = taskList,
      autoPlan = obj.optBoolean("autoPlan", true),
      dailySchedule = scheduleList,
      todayPendingCount = obj.optInt("todayPendingCount", 0).coerceAtLeast(0),
      todayMinutesLogged = obj.optInt("todayMinutesLogged", 0).coerceAtLeast(0),
      dailyGoalMin = obj.optInt("dailyGoalMin", 360).coerceIn(30, 1440),
      dueRevisionCount = obj.optInt("dueRevisionCount", 0).coerceAtLeast(0),
      overdueTaskCount = obj.optInt("overdueTaskCount", 0).coerceAtLeast(0),
      streakDays = obj.optInt("streakDays", 0).coerceAtLeast(0),
    )
  }

  private fun serializeSnapshot(s: ReminderSnapshot): JSONObject {
    val cfgObj =
      JSONObject().apply {
        put("enabled", s.config.enabled)
        put("morning", s.config.morning)
        put("morningTime", s.config.morningTime)
        put("tasks", s.config.tasks)
        put("leadMin", s.config.leadMin)
        put("rev", s.config.rev)
        put("revTime", s.config.revTime)
        put("evening", s.config.evening)
        put("eveningTime", s.config.eveningTime)
      }
    val arr = JSONArray()
    s.tasks.forEach { t ->
      arr.put(
        JSONObject().apply {
          put("id", t.id)
          put("title", t.title)
          put("subject", t.subject)
          put("subjectKey", t.subjectKey)
          put("date", t.date)
          put("start", t.start)
          put("end", t.end)
          put("durationMin", t.durationMin)
          put("alarm", t.alarm)
          put("autoFocus", t.autoFocus)
        }
      )
    }
    val schedArr = JSONArray()
    s.dailySchedule.forEach { slot ->
      schedArr.put(
        JSONObject().apply {
          put("id", slot.id)
          put("subject", slot.subject)
          put("subjectKey", slot.subjectKey)
          put("start", slot.start)
          put("end", slot.end)
          put("durationMin", slot.durationMin)
          put("alarm", slot.alarm)
          put("autoFocus", slot.autoFocus)
        }
      )
    }
    return JSONObject().apply {
      put("config", cfgObj)
      put("tasks", arr)
      put("autoPlan", s.autoPlan)
      put("dailySchedule", schedArr)
      put("todayPendingCount", s.todayPendingCount)
      put("todayMinutesLogged", s.todayMinutesLogged)
      put("dailyGoalMin", s.dailyGoalMin)
      put("dueRevisionCount", s.dueRevisionCount)
      put("overdueTaskCount", s.overdueTaskCount)
      put("streakDays", s.streakDays)
    }
  }

  private fun sanitizeTime(raw: String, fallback: String): String {
    val (h, m) = parseTimeHm(raw, -1, -1)
    return if (h in 0..23 && m in 0..59) String.format("%02d:%02d", h, m) else fallback
  }
}
