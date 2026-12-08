package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.auth.GoogleAuthManager

@Composable
fun WelcomeAuthScreen(
  isCheckingSession: Boolean,
  onAuthSuccess: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }

  var activeAuthAction by remember { mutableStateOf<String?>(null) }
  var errorMessage by remember { mutableStateOf<String?>(null) }

  fun launchGoogleAuth(actionTag: String) {
    errorMessage = null
    activeAuthAction = actionTag
    GoogleAuthManager.onGoogleSignInClicked(
      context = context,
      credentialManager = credentialManager,
      onAuthSuccess = {
        activeAuthAction = null
        onAuthSuccess()
      },
      onAuthError = { msg ->
        activeAuthAction = null
        errorMessage = msg
      },
      scope = scope,
      onAuthCancelled = {
        activeAuthAction = null
        errorMessage =
          "Sign-in was cancelled. Select a Google account, or tap Continue via Browser below."
      },
    )
  }

  fun launchBrowserGoogleAuth() {
    errorMessage = null
    activeAuthAction = "login"
    GoogleAuthManager.signInWithGoogleBrowser(
      context = context,
      onAuthSuccess = {
        activeAuthAction = null
        onAuthSuccess()
      },
      onAuthError = { msg ->
        activeAuthAction = null
        errorMessage = msg
      },
      scope = scope,
    )
  }

  Surface(
    modifier = modifier.fillMaxSize(),
    color = MaterialTheme.colorScheme.background,
  ) {
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .safeDrawingPadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 24.dp),
      contentAlignment = Alignment.Center,
    ) {
      val isWide = maxWidth >= 820.dp
      Column(
        modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(24.dp),
      ) {
        // Brand Header
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Box(
            modifier =
              Modifier.size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                  Brush.linearGradient(
                    colors =
                      listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.secondary,
                      )
                  )
                ),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "S",
              style = MaterialTheme.typography.titleLarge,
              fontFamily = FontFamily.Serif,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onPrimary,
            )
          }
          Column {
            Text(
              text = "SSC Master Hub",
              style = MaterialTheme.typography.titleMedium,
              fontFamily = FontFamily.Serif,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = "Preparation 2026–2027 · Cloud Synced",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        if (isWide) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
          ) {
            HeroSection(modifier = Modifier.weight(1.15f))
            AuthActionCard(
              isCheckingSession = isCheckingSession,
              activeAuthAction = activeAuthAction,
              errorMessage = errorMessage,
              onLoginClick = { launchGoogleAuth("login") },
              onRegisterClick = { launchGoogleAuth("register") },
              onBrowserSignInClick = { launchBrowserGoogleAuth() },
              modifier = Modifier.weight(0.85f),
            )
          }
        } else {
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
          ) {
            HeroSection(modifier = Modifier.fillMaxWidth())
            AuthActionCard(
              isCheckingSession = isCheckingSession,
              activeAuthAction = activeAuthAction,
              errorMessage = errorMessage,
              onLoginClick = { launchGoogleAuth("login") },
              onRegisterClick = { launchGoogleAuth("register") },
              onBrowserSignInClick = { launchBrowserGoogleAuth() },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun HeroSection(modifier: Modifier = Modifier) {
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Surface(
      shape = RoundedCornerShape(99.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Default.CloudDone,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = "Private Cloud Workspace · CGL · CHSL · MTS · GD · CPO · JE",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          fontWeight = FontWeight.SemiBold,
        )
      }
    }

    Text(
      text = "Your complete SSC preparation workspace, synced across every device.",
      style = MaterialTheme.typography.headlineMedium,
      fontFamily = FontFamily.Serif,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onBackground,
    )

    Text(
      text =
        "Track every syllabus topic, plan daily study sessions, take timed mock tests with negative marking, manage spaced revisions, and keep your notes safely stored under your Google account.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      FeatureHighlightRow(
        icon = Icons.AutoMirrored.Filled.MenuBook,
        title = "Complete Syllabus & Custom Topics",
        subtitle = "Track status, accuracy, completion dates, and personal notes across all SSC exams.",
      )
      FeatureHighlightRow(
        icon = Icons.Default.Timer,
        title = "Daily Planner, Focus Timer & Timed Mocks",
        subtitle = "Log focus sessions, practice quizzes, error notebook items, and full-length mock tests.",
      )
      FeatureHighlightRow(
        icon = Icons.Default.Analytics,
        title = "Spaced Revision & Readiness Analytics",
        subtitle = "Automatic revision schedules and live charts synced seamlessly to Cloud Firestore.",
      )
    }
  }
}

@Composable
private fun FeatureHighlightRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
) {
  Card(
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(36.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(20.dp),
          )
        }
      }
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun AuthActionCard(
  isCheckingSession: Boolean,
  activeAuthAction: String?,
  errorMessage: String?,
  onLoginClick: () -> Unit,
  onRegisterClick: () -> Unit,
  onBrowserSignInClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isBusy = isCheckingSession || activeAuthAction != null
  Card(
    modifier = modifier,
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(22.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = "Welcome to SSC Master Hub",
        style = MaterialTheme.typography.titleLarge,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text =
          "Sign in with your Google account to open your study dashboard or create a new private cloud workspace.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      if (isCheckingSession) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          Text(
            text = "Checking existing session…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (errorMessage != null) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth().testTag("auth_error_banner"),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = errorMessage,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(
              onClick = onBrowserSignInClick,
              enabled = !isBusy,
              modifier = Modifier.testTag("browser_google_signin_button"),
            ) {
              Text("Continue with Google via Browser", fontWeight = FontWeight.SemiBold)
            }
          }
        }
      }

      Button(
        onClick = onLoginClick,
        enabled = !isBusy,
        shape = RoundedCornerShape(12.dp),
        colors =
          ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        modifier =
          Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("login_with_google_button"),
      ) {
        if (activeAuthAction == "login") {
          CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            color = MaterialTheme.colorScheme.onPrimary,
            strokeWidth = 2.dp,
          )
          Spacer(Modifier.width(10.dp))
          Text("Signing in…")
        } else {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.Login,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text("Login with Google", fontWeight = FontWeight.SemiBold)
        }
      }

      OutlinedButton(
        onClick = onRegisterClick,
        enabled = !isBusy,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
        modifier =
          Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("register_with_google_button"),
      ) {
        if (activeAuthAction == "register") {
          CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 2.dp,
          )
          Spacer(Modifier.width(10.dp))
          Text("Creating account…")
        } else {
          Icon(
            imageVector = Icons.Default.PersonAdd,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text("Register with Google", fontWeight = FontWeight.SemiBold)
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outline)

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecurityNoteRow(
          icon = Icons.Default.CheckCircle,
          text = "Returning users resume immediately with all saved progress restored.",
        )
        SecurityNoteRow(
          icon = Icons.Default.AutoAwesome,
          text = "First-time Google sign-in automatically creates your private cloud profile.",
        )
        SecurityNoteRow(
          icon = Icons.Default.Lock,
          text = "Your syllabus, mocks, notes, and revisions are strictly isolated to your UID.",
        )
      }
    }
  }
}

@Composable
private fun SecurityNoteRow(icon: ImageVector, text: String) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.secondary,
      modifier = Modifier.size(16.dp).padding(top = 2.dp),
    )
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
