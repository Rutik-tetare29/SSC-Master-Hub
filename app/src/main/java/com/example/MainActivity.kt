package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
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

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent { MyApplicationTheme { AppContent() } }
  }
}

@Composable
fun AppContent() {
  val context = LocalContext.current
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
        onAuthSuccess = { currentUser = firebaseAuth.currentUser },
      )
    }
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
