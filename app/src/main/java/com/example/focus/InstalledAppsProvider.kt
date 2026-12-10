package com.example.focus

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

data class LaunchableAppItem(
  val packageName: String,
  val label: String,
  val isEntertainment: Boolean,
  val blocked: Boolean,
)

object InstalledAppsProvider {

  fun getInstalledLaunchableApps(context: Context): List<LaunchableAppItem> {
    val pm = context.packageManager
    val ownPkg = context.packageName
    val blockedSet = FocusPrefs.getBlockedPackages(context)

    // Exclude default home/launcher packages so users cannot lock out their home screen
    val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val launcherPkgs =
      runCatching {
          pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
        }
        .getOrDefault(emptySet())

    val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved =
      runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrDefault(emptyList())

    val seen = LinkedHashMap<String, LaunchableAppItem>()
    for (ri in resolved) {
      val actInfo = ri.activityInfo ?: continue
      val pkg = actInfo.packageName ?: continue
      if (pkg == ownPkg || pkg in launcherPkgs || pkg == "com.android.settings") continue
      if (seen.containsKey(pkg)) continue

      val label =
        runCatching { ri.loadLabel(pm).toString().trim() }
          .getOrNull()
          ?.takeIf { it.isNotEmpty() } ?: pkg

      val appInfo = actInfo.applicationInfo
      val category =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && appInfo != null) {
          appInfo.category
        } else {
          ApplicationInfo.CATEGORY_UNDEFINED
        }

      val isEnt = FocusPrefs.isEntertainmentPackage(pkg, label, category)
      seen[pkg] =
        LaunchableAppItem(
          packageName = pkg,
          label = label,
          isEntertainment = isEnt,
          blocked = pkg in blockedSet,
        )
    }

    return seen.values.sortedWith(
      compareByDescending<LaunchableAppItem> { it.blocked }
        .thenByDescending { it.isEntertainment }
        .thenBy { it.label.lowercase() }
    )
  }

  fun getInstalledLaunchableAppsJson(context: Context): String {
    val arr = JSONArray()
    for (item in getInstalledLaunchableApps(context)) {
      arr.put(
        JSONObject().apply {
          put("pkg", item.packageName)
          put("name", item.label)
          put("isEntertainment", item.isEntertainment)
          put("blocked", item.blocked)
        }
      )
    }
    return arr.toString()
  }

  fun getAppLabel(context: Context, packageName: String): String {
    return runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString().trim().ifEmpty { packageName }
      }
      .getOrDefault(packageName)
  }

  fun hasUsageStatsPermission(context: Context): Boolean {
    return runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
          ?: return false
        val mode =
          @Suppress("DEPRECATION")
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
              AppOpsManager.OPSTR_GET_USAGE_STATS,
              Process.myUid(),
              context.packageName,
            )
          } else {
            appOps.checkOpNoThrow(
              AppOpsManager.OPSTR_GET_USAGE_STATS,
              Process.myUid(),
              context.packageName,
            )
          }
        if (mode == AppOpsManager.MODE_DEFAULT) {
          context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
            PackageManager.PERMISSION_GRANTED
        } else {
          mode == AppOpsManager.MODE_ALLOWED
        }
      }
      .getOrDefault(false)
  }

  fun canDrawOverlays(context: Context): Boolean {
    return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
  }

  fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
      PackageManager.PERMISSION_GRANTED
  }

  fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    return runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
          ?: return true
        pm.isIgnoringBatteryOptimizations(context.packageName)
      }
      .getOrDefault(false)
  }

  fun canScheduleExactAlarms(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return runCatching {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager
          ?: return false
        am.canScheduleExactAlarms()
      }
      .getOrDefault(false)
  }

  fun hasAllRecommendedPermissions(context: Context): Boolean {
    return hasNotificationPermission(context) &&
      hasUsageStatsPermission(context) &&
      canDrawOverlays(context) &&
      isIgnoringBatteryOptimizations(context) &&
      canScheduleExactAlarms(context)
  }

  fun getPermissionsJson(context: Context): String {
    return JSONObject()
      .apply {
        put("usageAccess", hasUsageStatsPermission(context))
        put("overlay", canDrawOverlays(context))
        put("notifications", hasNotificationPermission(context))
        put("batteryUnrestricted", isIgnoringBatteryOptimizations(context))
        put("exactAlarms", canScheduleExactAlarms(context))
      }
      .toString()
  }

  fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val exact =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
          data = Uri.parse("package:${context.packageName}")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      val fallback =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
          data = Uri.parse("package:${context.packageName}")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      runCatching { context.startActivity(exact) }
        .recoverCatching { context.startActivity(fallback) }
    }
  }

  fun openUsageAccessSettings(context: Context) {
    val specific =
      Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    val general =
      Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(specific) }
      .recoverCatching { context.startActivity(general) }
  }

  fun openOverlaySettings(context: Context) {
    val intent =
      Intent(
          Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
          Uri.parse("package:${context.packageName}"),
        )
        .apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    val fallback =
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(intent) }
      .recoverCatching { context.startActivity(fallback) }
  }

  fun openBatteryOptimizationSettings(context: Context) {
    val appDetails =
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    val batteryList =
      Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(batteryList) }
      .recoverCatching { context.startActivity(appDetails) }
  }
}
