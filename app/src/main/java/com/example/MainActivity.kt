package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.GoogleAuthManager
import com.example.data.SscHubRepository
import com.example.focus.FocusBlockerService
import com.example.focus.FocusPrefs
import com.example.focus.InstalledAppsProvider
import com.example.notifications.DailyReminderScheduler
import com.example.notifications.TaskAlarmService
import com.example.ui.PermissionsSetupScreen
import com.example.ui.SscHubViewModel
import com.example.ui.SscHubWebScreen
import com.example.ui.StartupSplashScreen
import com.example.ui.WelcomeAuthScreen
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

data class AlarmFocusLaunch(
  val seq: Int,
  val taskId: String,
  val subjectKey: String,
  val durationMin: Int,
)

class MainActivity : ComponentActivity() {
  private var routeSeq = 0
  private var openRouteRequest by mutableStateOf<Pair<Int, String>?>(null)
  private var alarmFocusLaunch by mutableStateOf<AlarmFocusLaunch?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleIncomingIntent(intent)
    setContent {
      MyApplicationTheme {
        AppContent(
          openRouteRequest = openRouteRequest,
          alarmFocusLaunch = alarmFocusLaunch,
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIncomingIntent(intent)
  }

  private fun handleIncomingIntent(intent: Intent?) {
    if (intent == null) return
    val alarmSubjKey = intent.getStringExtra(TaskAlarmService.EXTRA_TASK_SUBJECT_KEY)?.trim()
    val alarmDuration = intent.getIntExtra(TaskAlarmService.EXTRA_TASK_DURATION, 0)
    if (!alarmSubjKey.isNullOrEmpty() && alarmDuration > 0) {
      routeSeq += 1
      alarmFocusLaunch =
        AlarmFocusLaunch(
          seq = routeSeq,
          taskId = intent.getStringExtra(TaskAlarmService.EXTRA_TASK_ID).orEmpty(),
          subjectKey = alarmSubjKey,
          durationMin = alarmDuration.coerceIn(5, 360),
        )
      return
    }
    val explicitRoute = intent.getStringExtra(DailyReminderScheduler.EXTRA_OPEN_ROUTE)?.trim()
    val openFocus = intent.getBooleanExtra(FocusBlockerService.EXTRA_OPEN_FOCUS_PAGE, false)
    val route =
      when {
        !explicitRoute.isNullOrEmpty() -> explicitRoute
        openFocus -> "focus"
        else -> null
      }
    if (route != null) {
      routeSeq += 1
      openRouteRequest = routeSeq to route
    }
  }
}

@Composable
fun AppContent(
  openRouteRequest: Pair<Int, String>? = null,
  alarmFocusLaunch: AlarmFocusLaunch? = null,
) {
  val context = LocalContext.current

  LaunchedEffect(context) {
    DailyReminderScheduler.rescheduleAll(context)
  }

  val firebaseAuth =
    remember(context) {
      runCatching {
        if (FirebaseApp.getApps(context).isEmpty()) {
          FirebaseApp.initializeApp(context)
        }
        if (FirebaseApp.getApps(context).isNotEmpty()) Firebase.auth else null
      }.getOrNull()
    }

  if (firebaseAuth == null) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          text = "Firebase Config Missing in APK",
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.SemiBold,
          textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
          text =
            "This APK was built without app/google-services.json. Add the GOOGLE_SERVICES_JSON secret in GitHub Actions (Settings -> Secrets and variables -> Actions) and rebuild the APK.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
    }
    return
  }

  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }

  var currentUser by remember { mutableStateOf<FirebaseUser?>(firebaseAuth.currentUser) }
  var isCheckingSession by remember { mutableStateOf(firebaseAuth.currentUser == null) }
  var needsOnboardingPermissions by
    remember {
      mutableStateOf(
        !FocusPrefs.hasCompletedPermissionSetup(context) &&
          !InstalledAppsProvider.hasAllRecommendedPermissions(context)
      )
    }
  var showSettingsPermissions by remember { mutableStateOf(false) }

  // AuthStateListener is the single source of truth for Firebase Authentication sessions
  DisposableEffect(firebaseAuth) {
    val listener =
      FirebaseAuth.AuthStateListener { auth ->
        currentUser = auth.currentUser
        if (auth.currentUser != null) {
          isCheckingSession = false
        }
      }
    firebaseAuth.addAuthStateListener(listener)
    onDispose { firebaseAuth.removeAuthStateListener(listener) }
  }

  // Silent auto sign-in for returning Google users
  LaunchedEffect(firebaseAuth) {
    if (firebaseAuth.currentUser == null) {
      GoogleAuthManager.attemptAutoSignIn(
        context = context,
        credentialManager = credentialManager,
        onAuthSuccess = {
          currentUser = firebaseAuth.currentUser
          isCheckingSession = false
        },
        onUnauthenticated = { isCheckingSession = false },
        scope = scope,
      )
    } else {
      isCheckingSession = false
    }
  }

  val user = currentUser
  if (user == null || user.uid.isBlank()) {
    if (isCheckingSession) {
      StartupSplashScreen(
        statusText = "Checking your Google session…",
        subText = "Opening your SSC Master Hub workspace",
      )
    } else {
      WelcomeAuthScreen(
        isCheckingSession = false,
        onAuthSuccess = {
          currentUser = firebaseAuth.currentUser
          if (
            !FocusPrefs.hasCompletedPermissionSetup(context) &&
              !InstalledAppsProvider.hasAllRecommendedPermissions(context)
          ) {
            needsOnboardingPermissions = true
          }
        },
      )
    }
  } else if (needsOnboardingPermissions) {
    PermissionsSetupScreen(
      userDisplayName = user.displayName.orEmpty(),
      isFromSettings = false,
      onComplete = {
        FocusPrefs.setCompletedPermissionSetup(context, true)
        needsOnboardingPermissions = false
        DailyReminderScheduler.rescheduleAll(context)
      },
    )
  } else if (showSettingsPermissions) {
    BackHandler { showSettingsPermissions = false }
    PermissionsSetupScreen(
      userDisplayName = user.displayName.orEmpty(),
      isFromSettings = true,
      onComplete = {
        FocusPrefs.setCompletedPermissionSetup(context, true)
        showSettingsPermissions = false
        DailyReminderScheduler.rescheduleAll(context)
      },
    )
  } else {
    val uid = user.uid
    key(uid) {
      val hubViewModel: SscHubViewModel =
        viewModel(
          key = uid,
          factory =
            viewModelFactory {
              initializer {
                val app =
                  checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                  }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                SscHubViewModel(
                  repository = SscHubRepository(db = db, databaseId = databaseId),
                  currentUserId = uid,
                  email = user.email.orEmpty(),
                  displayName = user.displayName.orEmpty(),
                  photoUrl = user.photoUrl?.toString(),
                )
              }
            },
        )
      SscHubWebScreen(
        viewModel = hubViewModel,
        openRouteRequest = openRouteRequest,
        alarmFocusLaunch = alarmFocusLaunch,
        onOpenPermissionsSetup = { showSettingsPermissions = true },
        onSignOutRequested = {
          GoogleAuthManager.signOut(
            credentialManager = credentialManager,
            scope = scope,
            onSignOutComplete = { currentUser = null },
          )
        },
      )
    }
  }
}
