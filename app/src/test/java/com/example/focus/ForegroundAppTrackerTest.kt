package com.example.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundAppTrackerTest {

  private val ownPkg = "com.aistudio.sscmasterhub.xkqpmz"
  private val ytPkg = "com.google.android.youtube"
  private val igPkg = "com.instagram.android"
  private val calcPkg = "com.google.android.calculator"
  private val launcherPkg = "com.google.android.apps.nexuslauncher"
  private val blocked = setOf(ytPkg, igPkg)

  @Test
  fun multiActivityTransition_splashStoppingAfterMainResumes_staysBlocked() {
    val tracker = ForegroundAppTracker(ownPkg)
    val events =
      listOf(
        UsageEventSample(ytPkg, "SplashActivity", ForegroundAppTracker.TYPE_RESUMED, 1000L),
        UsageEventSample(ytPkg, "HomeActivity", ForegroundAppTracker.TYPE_RESUMED, 1100L),
        UsageEventSample(ytPkg, "SplashActivity", ForegroundAppTracker.TYPE_PAUSED, 1120L),
        UsageEventSample(ytPkg, "SplashActivity", ForegroundAppTracker.TYPE_STOPPED, 1250L),
      )

    val result = tracker.evaluate(events, blocked, nowMs = 1500L)
    assertEquals(ytPkg, result.blockedPackage)
    assertEquals(1100L, result.blockedResumeTimestampMs)
  }

  @Test
  fun transientSystemUiShade_doesNotUnblockUnderlyingApp() {
    val tracker = ForegroundAppTracker(ownPkg)
    val events =
      listOf(
        UsageEventSample(igPkg, "MainActivity", ForegroundAppTracker.TYPE_RESUMED, 2000L),
        UsageEventSample("com.android.systemui", "StatusBar", ForegroundAppTracker.TYPE_RESUMED, 2100L),
        UsageEventSample("com.google.android.inputmethod.latin", "Keyboard", ForegroundAppTracker.TYPE_RESUMED, 2200L),
      )

    val result = tracker.evaluate(events, blocked, nowMs = 2500L)
    assertEquals(igPkg, result.blockedPackage)
  }

  @Test
  fun splitScreenWithBlockedAndAllowedApp_stillBlocksBlockedApp() {
    val tracker = ForegroundAppTracker(ownPkg)
    val events =
      listOf(
        UsageEventSample(ytPkg, "WatchActivity", ForegroundAppTracker.TYPE_RESUMED, 3000L),
        UsageEventSample(calcPkg, "Calculator", ForegroundAppTracker.TYPE_RESUMED, 3200L),
      )

    val result = tracker.evaluate(events, blocked, nowMs = 3500L)
    assertEquals(ytPkg, result.blockedPackage)
    assertEquals(calcPkg, result.topNonSystemPackage)
  }

  @Test
  fun reopenBlockedAppAfterGoingHome_detectsNewResumeTimestamp() {
    val tracker = ForegroundAppTracker(ownPkg)
    val events =
      listOf(
        UsageEventSample(ytPkg, "HomeActivity", ForegroundAppTracker.TYPE_RESUMED, 1000L),
        UsageEventSample(ytPkg, "HomeActivity", ForegroundAppTracker.TYPE_PAUSED, 1300L),
        UsageEventSample(launcherPkg, "Launcher", ForegroundAppTracker.TYPE_RESUMED, 1350L),
        UsageEventSample(launcherPkg, "Launcher", ForegroundAppTracker.TYPE_PAUSED, 4000L),
        UsageEventSample(ytPkg, "HomeActivity", ForegroundAppTracker.TYPE_RESUMED, 4100L),
      )

    val result = tracker.evaluate(events, blocked, nowMs = 4300L)
    assertEquals(ytPkg, result.blockedPackage)
    assertEquals(4100L, result.blockedResumeTimestampMs)
  }

  @Test
  fun lingeringBlockedAppWithNoRecentEvents_usesUsageStatsAndLastKnownFallback() {
    val tracker = ForegroundAppTracker(ownPkg)
    val first =
      tracker.evaluate(
        events = listOf(UsageEventSample(ytPkg, "HomeActivity", ForegroundAppTracker.TYPE_RESUMED, 1000L)),
        blockedPackages = blocked,
        nowMs = 2000L,
      )
    assertEquals(ytPkg, first.blockedPackage)

    // 3 minutes later: event window empty, tracker still remembers blocked app
    val lingering =
      tracker.evaluate(
        events = emptyList(),
        blockedPackages = blocked,
        recentStatsPackage = ytPkg,
        recentStatsLastTimeUsed = 189_000L,
        nowMs = 190_000L,
      )
    assertEquals(ytPkg, lingering.blockedPackage)
  }

  @Test
  fun ownAppOrAllowedStudyApp_isNeverBlocked() {
    val tracker = ForegroundAppTracker(ownPkg)
    val events =
      listOf(
        UsageEventSample(ytPkg, "HomeActivity", ForegroundAppTracker.TYPE_RESUMED, 1000L),
        UsageEventSample(ytPkg, "HomeActivity", ForegroundAppTracker.TYPE_PAUSED, 1300L),
        UsageEventSample(ownPkg, "MainActivity", ForegroundAppTracker.TYPE_RESUMED, 1400L),
      )

    val result = tracker.evaluate(events, blocked, nowMs = 1600L)
    assertNull(result.blockedPackage)
    assertEquals(ownPkg, result.topNonSystemPackage)
  }
}
