package com.example.focus

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FocusPrefsTest {

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    FocusPrefs.clearActiveTimer(context)
    FocusPrefs.setBlockedPackages(context, emptyList())
    FocusPrefs.consumePendingLogsJson(context)
  }

  @Test
  fun saveAndReloadTimerState_persistsAcrossAppClose() {
    val now = 1_700_000_000_000L
    val state =
      FocusTimerState(
        active = true,
        mode = "focus",
        endTimeMillis = now + 25 * 60 * 1000L,
        totalSec = 25 * 60,
        paused = false,
        pausedLeftSec = 25 * 60,
        focusMin = 25,
        breakMin = 5,
        subject = "Quant",
        taskId = "task-123",
        cycles = 1,
      )
    FocusPrefs.saveTimerState(context, state)

    val loaded = FocusPrefs.loadTimerState(context)
    assertTrue(loaded.active)
    assertEquals("focus", loaded.mode)
    assertEquals(25 * 60, loaded.remainingSec(now))
    assertTrue(loaded.isBlockingActive(now))
    assertEquals("Quant", loaded.subject)
    assertEquals("task-123", loaded.taskId)

    // After expiration, blocking stops automatically
    assertEquals(0, loaded.remainingSec(now + 26 * 60 * 1000L))
    assertFalse(loaded.isBlockingActive(now + 26 * 60 * 1000L))
  }

  @Test
  fun setBlockedPackages_excludesOwnAppAndPersistsSelection() {
    val saved =
      FocusPrefs.setBlockedPackages(
        context,
        listOf("com.google.android.youtube", "com.instagram.android", context.packageName, "  "),
      )

    assertEquals(setOf("com.google.android.youtube", "com.instagram.android"), saved)
    assertEquals(saved, FocusPrefs.getBlockedPackages(context))
    assertFalse(FocusPrefs.getBlockedPackages(context).contains(context.packageName))
  }

  @Test
  fun pendingFocusLogs_appendAndConsumeAtomically() {
    FocusPrefs.appendPendingLog(context, minutes = 25, subject = "Reasoning", taskId = "t1")
    FocusPrefs.appendPendingLog(context, minutes = 50, subject = "Quant", taskId = "")

    assertTrue(FocusPrefs.hasPendingLogs(context))
    val consumed = JSONArray(FocusPrefs.consumePendingLogsJson(context))
    assertEquals(2, consumed.length())
    assertEquals(25, consumed.getJSONObject(0).getInt("minutes"))
    assertEquals("Reasoning", consumed.getJSONObject(0).getString("subj"))
    assertEquals(50, consumed.getJSONObject(1).getInt("minutes"))

    // Second consume returns empty array
    assertFalse(FocusPrefs.hasPendingLogs(context))
    assertEquals("[]", FocusPrefs.consumePendingLogsJson(context))
  }

  @Test
  fun entertainmentDetection_flagsMediaAndGamesButNotStudyTools() {
    assertTrue(
      FocusPrefs.isEntertainmentPackage(
        "com.google.android.youtube",
        "YouTube",
        ApplicationInfo.CATEGORY_UNDEFINED,
      )
    )
    assertTrue(
      FocusPrefs.isEntertainmentPackage(
        "com.instagram.android",
        "Instagram",
        ApplicationInfo.CATEGORY_UNDEFINED,
      )
    )
    assertTrue(
      FocusPrefs.isEntertainmentPackage(
        "com.example.customgame",
        "Space Racer",
        ApplicationInfo.CATEGORY_GAME,
      )
    )
    assertFalse(
      FocusPrefs.isEntertainmentPackage(
        "com.android.calculator2",
        "Calculator",
        ApplicationInfo.CATEGORY_PRODUCTIVITY,
      )
    )
  }

  @Test
  fun isBlockingActive_staysTrueWhenPausedDuringFocus_andFalseDuringBreak() {
    val now = 1_700_000_000_000L
    val pausedFocus =
      FocusTimerState(
        active = true,
        mode = "focus",
        endTimeMillis = 0L,
        totalSec = 25 * 60,
        paused = true,
        pausedLeftSec = 10 * 60,
      )
    assertTrue(pausedFocus.isBlockingActive(now))

    val breakState =
      FocusTimerState(
        active = true,
        mode = "break",
        endTimeMillis = now + 5 * 60 * 1000L,
        totalSec = 5 * 60,
        paused = false,
        pausedLeftSec = 5 * 60,
      )
    assertFalse(breakState.isBlockingActive(now))
  }

  @Test
  fun updateBlockedPackagesRespectingActiveFocus_preventsRemovalsWhileActive_butAllowsAdditions() {
    val now = 1_700_000_000_000L
    FocusPrefs.setBlockedPackages(context, listOf("com.google.android.youtube"))
    FocusPrefs.saveTimerState(
      context,
      FocusTimerState(
        active = true,
        mode = "focus",
        endTimeMillis = now + 20 * 60 * 1000L,
        totalSec = 20 * 60,
      ),
    )

    // Attempting to clear or remove YouTube while Focus Mode is active keeps YouTube locked
    val afterClearAttempt =
      FocusPrefs.updateBlockedPackagesRespectingActiveFocus(context, emptyList(), now)
    assertEquals(setOf("com.google.android.youtube"), afterClearAttempt)

    // Adding Instagram while active succeeds while retaining YouTube
    val afterAdd =
      FocusPrefs.updateBlockedPackagesRespectingActiveFocus(
        context,
        listOf("com.instagram.android"),
        now,
      )
    assertEquals(setOf("com.google.android.youtube", "com.instagram.android"), afterAdd)

    // Once Focus Mode stops, removing/clearing works normally
    FocusPrefs.clearActiveTimer(context)
    val afterStop = FocusPrefs.updateBlockedPackagesRespectingActiveFocus(context, emptyList(), now)
    assertTrue(afterStop.isEmpty())
  }

  @Test
  fun emergencyUnlock_temporarilyUnlocksApps_andLimitsToThreeTimesPerDay() {
    val now = 1_700_000_000_000L
    val day1 = "2026-12-10"
    val day2 = "2026-12-11"

    assertEquals(0, FocusPrefs.getEmergencyUsedToday(context, day1))
    assertEquals(3, FocusPrefs.getEmergencyRemainingToday(context, day1))

    assertTrue(FocusPrefs.consumeEmergencyPass(context, day1))
    assertTrue(FocusPrefs.consumeEmergencyPass(context, day1))
    assertTrue(FocusPrefs.consumeEmergencyPass(context, day1))
    // 4th attempt on same day must fail
    assertFalse(FocusPrefs.consumeEmergencyPass(context, day1))
    assertEquals(3, FocusPrefs.getEmergencyUsedToday(context, day1))
    assertEquals(0, FocusPrefs.getEmergencyRemainingToday(context, day1))

    // Next day resets back to 3 passes
    assertEquals(0, FocusPrefs.getEmergencyUsedToday(context, day2))
    assertEquals(3, FocusPrefs.getEmergencyRemainingToday(context, day2))
    assertTrue(FocusPrefs.consumeEmergencyPass(context, day2))
    assertEquals(2, FocusPrefs.getEmergencyRemainingToday(context, day2))

    // During active emergency unlock, focus timer stays paused while apps are temporarily unlocked
    val emergencyState =
      FocusTimerState(
        active = true,
        mode = "focus",
        endTimeMillis = 0L,
        totalSec = 45 * 60,
        paused = true,
        pausedLeftSec = 20 * 60,
        emergencyActive = true,
        emergencyEndTimeMillis = now + FocusPrefs.EMERGENCY_DURATION_SEC * 1000L,
      )
    FocusPrefs.saveTimerState(context, emergencyState)
    val loaded = FocusPrefs.loadTimerState(context)
    assertTrue(loaded.emergencyActive)
    assertEquals(20 * 60, loaded.remainingSec(now))
    assertEquals(300, loaded.emergencyRemainingSec(now))
    assertFalse(loaded.isBlockingActive(now))
    assertEquals(0, loaded.emergencyRemainingSec(now + 301_000L))
  }

  @Test
  fun permissionSetupFlag_persistsCorrectly() {
    FocusPrefs.setCompletedPermissionSetup(context, false)
    assertFalse(FocusPrefs.hasCompletedPermissionSetup(context))
    FocusPrefs.setCompletedPermissionSetup(context, true)
    assertTrue(FocusPrefs.hasCompletedPermissionSetup(context))
  }
}
