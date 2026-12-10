package com.example.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.focus.InstalledAppsProvider

private data class PermissionsSnapshot(
  val notifications: Boolean,
  val exactAlarms: Boolean,
  val usageAccess: Boolean,
  val overlay: Boolean,
  val batteryUnrestricted: Boolean,
) {
  val grantedCount: Int
    get() = listOf(notifications, exactAlarms, usageAccess, overlay, batteryUnrestricted).count { it }
  val allGranted: Boolean
    get() = grantedCount == 5
}

@Composable
fun PermissionsSetupScreen(
  userDisplayName: String,
  isFromSettings: Boolean = false,
  onComplete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  fun readSnapshot() =
    PermissionsSnapshot(
      notifications = InstalledAppsProvider.hasNotificationPermission(context),
      exactAlarms = InstalledAppsProvider.canScheduleExactAlarms(context),
      usageAccess = InstalledAppsProvider.hasUsageStatsPermission(context),
      overlay = InstalledAppsProvider.canDrawOverlays(context),
      batteryUnrestricted = InstalledAppsProvider.isIgnoringBatteryOptimizations(context),
    )

  var snapshot by remember { mutableStateOf(readSnapshot()) }
  var notifAskedOnce by remember { mutableStateOf(false) }

  val notifLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      notifAskedOnce = true
      snapshot = readSnapshot()
    }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        snapshot = readSnapshot()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(
      modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Column(
        modifier =
          Modifier.weight(1f)
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Spacer(Modifier.height(8.dp))

        Box(
          modifier =
            Modifier.size(64.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.VerifiedUser,
            contentDescription = "Mobile Permissions Setup",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(34.dp),
          )
        }

        Spacer(Modifier.height(14.dp))

        val greeting =
          if (isFromSettings) {
            "Mobile Permissions"
          } else if (userDisplayName.isNotBlank()) {
            "Welcome, ${userDisplayName.substringBefore(" ")}"
          } else {
            "Quick Device Setup"
          }

        Text(
          text = greeting,
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(6.dp))

        Text(
          text =
            "Grant these Android permissions once so Focus Mode app blocking, daily study reminders, and task alerts work reliably without hunting through Settings later.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(14.dp))

        Surface(
          shape = RoundedCornerShape(999.dp),
          color =
            if (snapshot.allGranted) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.secondaryContainer,
        ) {
          Text(
            text =
              if (snapshot.allGranted) "All 5 permissions enabled — ready for Alarms, Focus Mode & Reminders"
              else "${snapshot.grantedCount} of 5 permissions enabled",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color =
              if (snapshot.allGranted) MaterialTheme.colorScheme.onPrimaryContainer
              else MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
          )
        }

        Spacer(Modifier.height(18.dp))

        PermissionCard(
          icon = Icons.Rounded.Alarm,
          title = "Exact Task Start Alarms",
          description =
            "Rings on the exact starting minute of each daily subject/task in your planner—even when the screen is off or in Doze mode.",
          granted = snapshot.exactAlarms,
          actionLabel = "Allow Exact Alarms",
          testTag = "perm_exact_alarms_btn",
          onAction = { InstalledAppsProvider.openExactAlarmSettings(context) },
        )

        Spacer(Modifier.height(12.dp))

        PermissionCard(
          icon = Icons.Rounded.NotificationsActive,
          title = "Daily & Task Notifications",
          description =
            "Sends morning study plans, task start reminders, spaced revision nudges, and Focus Mode timer status.",
          granted = snapshot.notifications,
          actionLabel = if (notifAskedOnce) "Open App Settings" else "Allow Notifications",
          testTag = "perm_notifications_btn",
          onAction = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notifAskedOnce) {
              runCatching { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            } else {
              val intent =
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                  putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
              val fallback =
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                  data = Uri.parse("package:${context.packageName}")
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
              runCatching { context.startActivity(intent) }
                .recoverCatching { context.startActivity(fallback) }
            }
          },
        )

        Spacer(Modifier.height(12.dp))

        PermissionCard(
          icon = Icons.Rounded.Security,
          title = "Usage Access (App Blocker)",
          description =
            "Detects when a blocked entertainment or social app is opened during an active Focus Mode timer.",
          granted = snapshot.usageAccess,
          actionLabel = "Grant Usage Access",
          testTag = "perm_usage_access_btn",
          onAction = { InstalledAppsProvider.openUsageAccessSettings(context) },
        )

        Spacer(Modifier.height(12.dp))

        PermissionCard(
          icon = Icons.Rounded.Layers,
          title = "Display Over Other Apps",
          description =
            "Shows the full-screen Focus Shield immediately on Android 11+ whenever a blocked app is launched.",
          granted = snapshot.overlay,
          actionLabel = "Allow Focus Shield",
          testTag = "perm_overlay_btn",
          onAction = { InstalledAppsProvider.openOverlaySettings(context) },
        )

        Spacer(Modifier.height(12.dp))

        PermissionCard(
          icon = Icons.Rounded.BatteryChargingFull,
          title = "Unrestricted Battery",
          description =
            "Prevents Android from pausing your Focus Mode blocker or delaying daily study notifications in the background.",
          granted = snapshot.batteryUnrestricted,
          actionLabel = "Set Unrestricted",
          testTag = "perm_battery_btn",
          onAction = { InstalledAppsProvider.openBatteryOptimizationSettings(context) },
        )

        Spacer(Modifier.height(16.dp))
      }

      Column(
        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Button(
          onClick = onComplete,
          modifier =
            Modifier.fillMaxWidth().height(52.dp).testTag("permissions_continue_button"),
          shape = RoundedCornerShape(14.dp),
        ) {
          Text(
            text =
              when {
                isFromSettings -> "Done — Back to Hub"
                snapshot.allGranted -> "All Set — Continue to SSC Master Hub"
                else -> "Continue to SSC Master Hub"
              },
            fontWeight = FontWeight.SemiBold,
          )
        }

        if (!isFromSettings && !snapshot.allGranted) {
          Spacer(Modifier.height(4.dp))
          TextButton(
            onClick = onComplete,
            modifier = Modifier.testTag("permissions_skip_button"),
          ) {
            Text(
              text = "Skip for now (you can enable anytime in Settings)",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PermissionCard(
  icon: ImageVector,
  title: String,
  description: String,
  granted: Boolean,
  actionLabel: String,
  testTag: String,
  onAction: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors =
      CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
      ),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(42.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(
                if (granted) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface
              ),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else icon,
            contentDescription = title,
            tint =
              if (granted) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
          )
        }

        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text = if (granted) "Enabled and ready" else "Action needed",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color =
              if (granted) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.error,
          )
        }
      }

      Spacer(Modifier.height(8.dp))

      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      if (!granted) {
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
          onClick = onAction,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag(testTag),
          shape = RoundedCornerShape(12.dp),
        ) {
          Text(text = actionLabel, fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}
