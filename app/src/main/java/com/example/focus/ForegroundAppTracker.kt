package com.example.focus

import android.app.usage.UsageEvents
import android.os.Build

/**
 * Pure, testable Android 11+ (API 30+) foreground activity state machine.
 *
 * Tracks resumed state per (packageName, className) component instead of package-only.
 * This fixes the classic Android blocker bug where Activity A's delayed ACTIVITY_STOPPED
 * event cancels Activity B's ACTIVITY_RESUMED inside the same app (e.g. YouTube splash -> main),
 * causing intermittent "sometimes blocks, sometimes opens" behavior.
 */
data class UsageEventSample(
  val packageName: String,
  val className: String,
  val eventType: Int,
  val timestampMs: Long,
)

data class ForegroundDetectionResult(
  val blockedPackage: String?,
  val blockedResumeTimestampMs: Long,
  val topNonSystemPackage: String?,
)

class ForegroundAppTracker(private val ownPackageName: String) {

  private var lastKnownForegroundPkg: String? = null
  private var lastKnownForegroundTs: Long = 0L

  fun reset(initialPackage: String? = ownPackageName) {
    lastKnownForegroundPkg = initialPackage
    lastKnownForegroundTs = 0L
  }

  fun evaluate(
    events: List<UsageEventSample>,
    blockedPackages: Set<String>,
    recentStatsPackage: String? = null,
    recentStatsLastTimeUsed: Long = 0L,
    nowMs: Long = System.currentTimeMillis(),
  ): ForegroundDetectionResult {
    // Track currently resumed activities per component key ("pkg#cls")
    val activeComponents = LinkedHashMap<String, Long>()
    val latestResumeByPkg = LinkedHashMap<String, Long>()
    val latestStopByPkg = LinkedHashMap<String, Long>()
    var sawAnyRelevantEvent = false

    for (ev in events) {
      val pkg = ev.packageName.trim()
      if (pkg.isEmpty() || isTransientSystemPackage(pkg)) continue

      val cls = ev.className.trim().ifEmpty { "*" }
      val key = "$pkg#$cls"

      when {
        isResumeEvent(ev.eventType) -> {
          sawAnyRelevantEvent = true
          activeComponents[key] = ev.timestampMs
          val prev = latestResumeByPkg[pkg] ?: 0L
          if (ev.timestampMs >= prev) {
            latestResumeByPkg[pkg] = ev.timestampMs
          }
        }

        isPauseOrStopEvent(ev.eventType) -> {
          sawAnyRelevantEvent = true
          activeComponents.remove(key)
          // Also clear wildcard fallback entry if present
          if (cls != "*") activeComponents.remove("$pkg#*")
          val prev = latestStopByPkg[pkg] ?: 0L
          if (ev.timestampMs >= prev) {
            latestStopByPkg[pkg] = ev.timestampMs
          }
        }
      }
    }

    // 1. Check all currently active (resumed and not stopped) components.
    //    Handles multi-activity apps AND Android 11+ split-screen / floating windows:
    //    if ANY currently resumed window belongs to a blocked package, block it!
    var bestBlockedPkg: String? = null
    var bestBlockedTs = 0L
    var topPkg: String? = null
    var topTs = 0L

    for ((key, ts) in activeComponents) {
      val pkg = key.substringBefore('#')
      if (ts >= topTs) {
        topTs = ts
        topPkg = pkg
      }
      if (pkg != ownPackageName && pkg in blockedPackages && ts >= bestBlockedTs) {
        bestBlockedTs = ts
        bestBlockedPkg = pkg
      }
    }

    if (topPkg != null) {
      lastKnownForegroundPkg = topPkg
      lastKnownForegroundTs = topTs
      return ForegroundDetectionResult(
        blockedPackage = bestBlockedPkg,
        blockedResumeTimestampMs = bestBlockedTs,
        topNonSystemPackage = topPkg,
      )
    }

    // 2. If events were observed but activeComponents is empty (for instance, a single-activity app
    //    had a resume followed by a pause when an overlay/dialog appeared, OR user went to Home):
    if (sawAnyRelevantEvent) {
      // Find the most recently resumed package overall. If its latest resume is newer than its
      // latest stop/pause, it's still active; otherwise the app transitioned out.
      val latestResumeEntry = latestResumeByPkg.maxByOrNull { it.value }
      if (latestResumeEntry != null) {
        val pkg = latestResumeEntry.key
        val resTs = latestResumeEntry.value
        val stopTs = latestStopByPkg[pkg] ?: 0L
        if (resTs > stopTs) {
          lastKnownForegroundPkg = pkg
          lastKnownForegroundTs = resTs
          val blocked = if (pkg != ownPackageName && pkg in blockedPackages) pkg else null
          return ForegroundDetectionResult(
            blockedPackage = blocked,
            blockedResumeTimestampMs = if (blocked != null) resTs else 0L,
            topNonSystemPackage = pkg,
          )
        }
      }
      lastKnownForegroundPkg = null
      lastKnownForegroundTs = 0L
      return ForegroundDetectionResult(null, 0L, null)
    }

    // 3. No usage events in the query window (user stayed inside the same app for > window):
    //    Check UsageStats fallback first, then fall back to lastKnownForegroundPkg.
    val fallbackPkg =
      recentStatsPackage
        ?.trim()
        ?.takeIf {
          it.isNotEmpty() && !isTransientSystemPackage(it) && recentStatsLastTimeUsed >= nowMs - 20_000L
        } ?: lastKnownForegroundPkg

    val fallbackTs =
      if (fallbackPkg == recentStatsPackage && recentStatsLastTimeUsed > 0L) {
        recentStatsLastTimeUsed
      } else {
        lastKnownForegroundTs
      }

    if (fallbackPkg != null) {
      lastKnownForegroundPkg = fallbackPkg
      lastKnownForegroundTs = fallbackTs
      val blocked = if (fallbackPkg != ownPackageName && fallbackPkg in blockedPackages) fallbackPkg else null
      return ForegroundDetectionResult(
        blockedPackage = blocked,
        blockedResumeTimestampMs = if (blocked != null) fallbackTs else 0L,
        topNonSystemPackage = fallbackPkg,
      )
    }

    return ForegroundDetectionResult(null, 0L, null)
  }

  companion object {
    // Event type numeric values match android.app.usage.UsageEvents.Event across API 24-36:
    // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND = 1
    // ACTIVITY_PAUSED / MOVE_TO_BACKGROUND = 2
    // ACTIVITY_STOPPED = 23
    const val TYPE_RESUMED = 1
    const val TYPE_PAUSED = 2
    const val TYPE_STOPPED = 23

    private val TRANSIENT_SYSTEM_PACKAGES =
      setOf(
        "com.android.systemui",
        "android",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.honeyboard",
        "com.touchtype.swiftkey",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
      )

    fun isTransientSystemPackage(pkg: String): Boolean {
      return pkg in TRANSIENT_SYSTEM_PACKAGES || pkg.contains("inputmethod")
    }

    fun isResumeEvent(eventType: Int): Boolean {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        eventType == UsageEvents.Event.ACTIVITY_RESUMED || eventType == TYPE_RESUMED
      } else {
        eventType == TYPE_RESUMED
      }
    }

    fun isPauseOrStopEvent(eventType: Int): Boolean {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
          eventType == UsageEvents.Event.ACTIVITY_STOPPED ||
          eventType == TYPE_PAUSED ||
          eventType == TYPE_STOPPED
      } else {
        eventType == TYPE_PAUSED || eventType == TYPE_STOPPED
      }
    }
  }
}
