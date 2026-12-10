package com.example.focus

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

data class FocusTimerState(
  val active: Boolean = false,
  val mode: String = "focus",
  val endTimeMillis: Long = 0L,
  val totalSec: Int = 25 * 60,
  val paused: Boolean = false,
  val pausedLeftSec: Int = 0,
  val focusMin: Int = 25,
  val breakMin: Int = 0,
  val subject: String = "Quant",
  val taskId: String = "",
  val cycles: Int = 0,
  val emergencyActive: Boolean = false,
  val emergencyEndTimeMillis: Long = 0L,
) {
  fun remainingSec(nowMillis: Long = System.currentTimeMillis()): Int {
    if (!active) return 0
    if (paused || emergencyActive) return pausedLeftSec.coerceAtLeast(0)
    val diffMs = endTimeMillis - nowMillis
    if (diffMs <= 0L) return 0
    return ((diffMs + 999L) / 1000L).toInt().coerceAtLeast(0)
  }

  fun emergencyRemainingSec(nowMillis: Long = System.currentTimeMillis()): Int {
    if (!active || !emergencyActive) return 0
    val diffMs = emergencyEndTimeMillis - nowMillis
    if (diffMs <= 0L) return 0
    return ((diffMs + 999L) / 1000L).toInt().coerceAtLeast(0)
  }

  fun isBlockingActive(nowMillis: Long = System.currentTimeMillis()): Boolean {
    return active && mode == "focus" && !emergencyActive && remainingSec(nowMillis) > 0
  }

  fun toJson(
    blockedCount: Int,
    emergencyUsedToday: Int = 0,
    emergencyRemainingToday: Int = FocusPrefs.MAX_DAILY_EMERGENCIES,
    nowMillis: Long = System.currentTimeMillis(),
  ): JSONObject {
    val left = remainingSec(nowMillis)
    val emLeft = emergencyRemainingSec(nowMillis)
    return JSONObject().apply {
      put("active", active)
      put("mode", mode)
      put("endTimeMillis", endTimeMillis)
      put("totalSec", totalSec)
      put("left", left)
      put("paused", paused)
      put("focusMin", focusMin)
      put("breakMin", breakMin)
      put("subj", subject)
      put("taskId", taskId)
      put("cycles", cycles)
      put("blockedCount", blockedCount)
      put("blockingActive", isBlockingActive(nowMillis))
      put("emergencyActive", emergencyActive)
      put("emergencyLeft", emLeft)
      put("emergencyEndTimeMillis", emergencyEndTimeMillis)
      put("emergencyUsedToday", emergencyUsedToday)
      put("emergencyRemainingToday", emergencyRemainingToday)
      put("emergencyMaxPerDay", FocusPrefs.MAX_DAILY_EMERGENCIES)
      put("emergencyDurationSec", FocusPrefs.EMERGENCY_DURATION_SEC)
    }
  }
}

object FocusPrefs {
  const val MAX_DAILY_EMERGENCIES = 3
  const val EMERGENCY_DURATION_SEC = 5 * 60

  private const val PREFS_NAME = "ssc_focus_blocker_prefs"
  private const val KEY_ACTIVE = "active"
  private const val KEY_MODE = "mode"
  private const val KEY_END_TIME_MS = "end_time_ms"
  private const val KEY_TOTAL_SEC = "total_sec"
  private const val KEY_PAUSED = "paused"
  private const val KEY_PAUSED_LEFT_SEC = "paused_left_sec"
  private const val KEY_FOCUS_MIN = "focus_min"
  private const val KEY_BREAK_MIN = "break_min"
  private const val KEY_SUBJECT = "subject"
  private const val KEY_TASK_ID = "task_id"
  private const val KEY_CYCLES = "cycles"
  private const val KEY_EMERGENCY_ACTIVE = "emergency_active"
  private const val KEY_EMERGENCY_END_MS = "emergency_end_ms"
  private const val KEY_EMERGENCY_DATE = "emergency_usage_date"
  private const val KEY_EMERGENCY_COUNT = "emergency_usage_count"
  private const val KEY_PERMISSIONS_SETUP_DONE = "permissions_setup_done"
  private const val KEY_BLOCKED_PACKAGES = "blocked_packages"
  private const val KEY_PENDING_LOGS = "pending_logs"

  private val ENTERTAINMENT_PACKAGE_KEYWORDS =
    listOf(
      "youtube",
      "instagram",
      "facebook",
      "katana",
      "orca",
      "snapchat",
      "twitter",
      "musically",
      "zhiliaoapp",
      "tiktok",
      "reddit",
      "netflix",
      "amazon.avod",
      "hotstar",
      "jiocinema",
      "jioplay",
      "sonyliv",
      "zee5",
      "voot",
      "mxtech",
      "spotify",
      "gaana",
      "wynk",
      "jiosaavn",
      "twitch",
      "discord",
      "pinterest",
      "whatsapp",
      "telegram",
      "pubg",
      "imobile",
      "freefire",
      "supercell",
      "candycrush",
      "roblox",
      "minecraft",
      "ludo",
      "dream11",
      "sharechat",
      "moj",
      "barcelona", // Threads
      "vimeo",
      "dailymotion",
      "crunchyroll",
      "primevideo",
      "disney",
      "hulu",
      "hbomax",
      "games",
      "play.games",
    )

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun todayDateKey(nowMillis: Long = System.currentTimeMillis()): String {
    val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val y = cal.get(Calendar.YEAR)
    val m = cal.get(Calendar.MONTH) + 1
    val d = cal.get(Calendar.DAY_OF_MONTH)
    return String.format("%04d-%02d-%02d", y, m, d)
  }

  @Synchronized
  fun getEmergencyUsedToday(
    context: Context,
    dateKey: String = todayDateKey(),
  ): Int {
    val p = prefs(context)
    val storedDate = p.getString(KEY_EMERGENCY_DATE, "") ?: ""
    if (storedDate != dateKey) return 0
    return p.getInt(KEY_EMERGENCY_COUNT, 0).coerceIn(0, MAX_DAILY_EMERGENCIES)
  }

  @Synchronized
  fun getEmergencyRemainingToday(
    context: Context,
    dateKey: String = todayDateKey(),
  ): Int = (MAX_DAILY_EMERGENCIES - getEmergencyUsedToday(context, dateKey)).coerceAtLeast(0)

  @Synchronized
  fun consumeEmergencyPass(
    context: Context,
    dateKey: String = todayDateKey(),
  ): Boolean {
    val used = getEmergencyUsedToday(context, dateKey)
    if (used >= MAX_DAILY_EMERGENCIES) return false
    prefs(context)
      .edit()
      .putString(KEY_EMERGENCY_DATE, dateKey)
      .putInt(KEY_EMERGENCY_COUNT, used + 1)
      .apply()
    return true
  }

  @Synchronized
  fun hasCompletedPermissionSetup(context: Context): Boolean =
    prefs(context).getBoolean(KEY_PERMISSIONS_SETUP_DONE, false)

  @Synchronized
  fun setCompletedPermissionSetup(context: Context, completed: Boolean) {
    prefs(context).edit().putBoolean(KEY_PERMISSIONS_SETUP_DONE, completed).apply()
  }

  @Synchronized
  fun loadTimerState(context: Context): FocusTimerState {
    val p = prefs(context)
    return FocusTimerState(
      active = p.getBoolean(KEY_ACTIVE, false),
      mode = p.getString(KEY_MODE, "focus") ?: "focus",
      endTimeMillis = p.getLong(KEY_END_TIME_MS, 0L),
      totalSec = p.getInt(KEY_TOTAL_SEC, 25 * 60),
      paused = p.getBoolean(KEY_PAUSED, false),
      pausedLeftSec = p.getInt(KEY_PAUSED_LEFT_SEC, 0),
      focusMin = p.getInt(KEY_FOCUS_MIN, 25),
      breakMin = p.getInt(KEY_BREAK_MIN, 0),
      subject = p.getString(KEY_SUBJECT, "Quant") ?: "Quant",
      taskId = p.getString(KEY_TASK_ID, "") ?: "",
      cycles = p.getInt(KEY_CYCLES, 0),
      emergencyActive = p.getBoolean(KEY_EMERGENCY_ACTIVE, false),
      emergencyEndTimeMillis = p.getLong(KEY_EMERGENCY_END_MS, 0L),
    )
  }

  @Synchronized
  fun saveTimerState(context: Context, state: FocusTimerState) {
    prefs(context)
      .edit()
      .putBoolean(KEY_ACTIVE, state.active)
      .putString(KEY_MODE, state.mode)
      .putLong(KEY_END_TIME_MS, state.endTimeMillis)
      .putInt(KEY_TOTAL_SEC, state.totalSec)
      .putBoolean(KEY_PAUSED, state.paused)
      .putInt(KEY_PAUSED_LEFT_SEC, state.pausedLeftSec)
      .putInt(KEY_FOCUS_MIN, state.focusMin)
      .putInt(KEY_BREAK_MIN, state.breakMin)
      .putString(KEY_SUBJECT, state.subject)
      .putString(KEY_TASK_ID, state.taskId)
      .putInt(KEY_CYCLES, state.cycles)
      .putBoolean(KEY_EMERGENCY_ACTIVE, state.emergencyActive)
      .putLong(KEY_EMERGENCY_END_MS, state.emergencyEndTimeMillis)
      .apply()
  }

  @Synchronized
  fun clearActiveTimer(context: Context) {
    val current = loadTimerState(context)
    saveTimerState(
      context,
      current.copy(
        active = false,
        endTimeMillis = 0L,
        paused = false,
        pausedLeftSec = 0,
        emergencyActive = false,
        emergencyEndTimeMillis = 0L,
      ),
    )
  }

  @Synchronized
  fun getBlockedPackages(context: Context): Set<String> {
    val raw = prefs(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet()
    val ownPkg = context.packageName
    return raw.asSequence().map { it.trim() }.filter { it.isNotEmpty() && it != ownPkg }.toSet()
  }

  @Synchronized
  fun setBlockedPackages(context: Context, packages: Collection<String>): Set<String> {
    val ownPkg = context.packageName
    val clean =
      packages.asSequence().map { it.trim() }.filter { it.isNotEmpty() && it != ownPkg }.toSet()
    prefs(context).edit().putStringSet(KEY_BLOCKED_PACKAGES, LinkedHashSet(clean)).apply()
    return clean
  }

  @Synchronized
  fun updateBlockedPackagesRespectingActiveFocus(
    context: Context,
    packages: Collection<String>,
    nowMillis: Long = System.currentTimeMillis(),
  ): Set<String> {
    val ownPkg = context.packageName
    val requested =
      packages.asSequence().map { it.trim() }.filter { it.isNotEmpty() && it != ownPkg }.toSet()
    val state = loadTimerState(context)
    val finalSet =
      if (state.isBlockingActive(nowMillis) || (state.active && state.emergencyActive)) {
        // Focus lock: allow adding more apps while active, but prevent removing already-blocked apps.
        getBlockedPackages(context) + requested
      } else {
        requested
      }
    prefs(context).edit().putStringSet(KEY_BLOCKED_PACKAGES, LinkedHashSet(finalSet)).apply()
    return finalSet
  }

  @Synchronized
  fun appendPendingLog(
    context: Context,
    minutes: Int,
    subject: String,
    taskId: String,
    completedAtMillis: Long = System.currentTimeMillis(),
  ) {
    if (minutes <= 0) return
    val p = prefs(context)
    val existing =
      runCatching { JSONArray(p.getString(KEY_PENDING_LOGS, "[]") ?: "[]") }
        .getOrElse { JSONArray() }
    existing.put(
      JSONObject().apply {
        put("minutes", minutes)
        put("subj", subject.ifBlank { "Quant" })
        put("taskId", taskId)
        put("completedAt", completedAtMillis)
      }
    )
    p.edit().putString(KEY_PENDING_LOGS, existing.toString()).apply()
  }

  @Synchronized
  fun consumePendingLogsJson(context: Context): String {
    val p = prefs(context)
    val raw = p.getString(KEY_PENDING_LOGS, "[]") ?: "[]"
    if (raw != "[]") {
      p.edit().putString(KEY_PENDING_LOGS, "[]").apply()
    }
    return raw
  }

  @Synchronized
  fun hasPendingLogs(context: Context): Boolean {
    val raw = prefs(context).getString(KEY_PENDING_LOGS, "[]") ?: "[]"
    return runCatching { JSONArray(raw).length() > 0 }.getOrDefault(false)
  }

  fun isEntertainmentPackage(packageName: String, appLabel: String, category: Int): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      if (
        category == ApplicationInfo.CATEGORY_GAME ||
          category == ApplicationInfo.CATEGORY_VIDEO ||
          category == ApplicationInfo.CATEGORY_SOCIAL ||
          category == ApplicationInfo.CATEGORY_AUDIO
      ) {
        return true
      }
    }
    val pkgLower = packageName.lowercase()
    val labelLower = appLabel.lowercase()
    return ENTERTAINMENT_PACKAGE_KEYWORDS.any { kw ->
      pkgLower.contains(kw) || labelLower.contains(kw)
    }
  }
}
