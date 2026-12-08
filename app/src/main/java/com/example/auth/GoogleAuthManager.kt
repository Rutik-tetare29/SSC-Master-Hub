package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.auth
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

object GoogleAuthManager {
  private const val TAG = "Auth"
  private const val REGISTERED_DEBUG_SHA1 = "659ffe63751fb490e1601ca0a1dc72dc6e99d765"

  private fun resolveWebClientId(context: Context): String? {
    val resId =
      context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
    if (resId == 0) return null
    return runCatching { context.getString(resId) }.getOrNull()?.takeIf { it.isNotBlank() }
  }

  @Suppress("DEPRECATION")
  private fun getSigningSha1Hex(context: Context): String? {
    return runCatching {
      val signatures =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          val info =
            context.packageManager.getPackageInfo(
              context.packageName,
              PackageManager.GET_SIGNING_CERTIFICATES,
            )
          val signingInfo = info.signingInfo ?: return null
          if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
          } else {
            signingInfo.signingCertificateHistory
          }
        } else {
          context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_SIGNATURES,
          ).signatures
        }
      val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return null
      val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
      digest.joinToString("") { "%02x".format(it) }
    }.getOrNull()
  }

  private fun shouldAutoFallbackToWebOAuth(context: Context, message: String?): Boolean {
    val lower = message.orEmpty().lowercase()
    if (
      lower.contains("reauth") ||
        lower.contains("[16]") ||
        lower.contains("16:") ||
        lower.contains("developer") ||
        lower.contains("caller") ||
        lower.contains("sha") ||
        lower.contains("cannot find a matching") ||
        lower.contains("no credential") ||
        lower.contains("failed")
    ) {
      return true
    }
    val currentSha1 = getSigningSha1Hex(context)
    if (currentSha1 != null && !currentSha1.equals(REGISTERED_DEBUG_SHA1, ignoreCase = true)) {
      Log.w(TAG, "APK SHA-1 ($currentSha1) differs from registered Firebase debug SHA-1; falling back to Google OAuth.")
      return true
    }
    return false
  }

  /**
   * Silent startup check for a returning Google user using GetGoogleIdOption (one option per request).
   */
  fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope,
  ) {
    if (Firebase.auth.currentUser != null) {
      onAuthSuccess()
      return
    }
    val clientId = resolveWebClientId(context)
    if (clientId == null) {
      onUnauthenticated()
      return
    }
    val googleIdOption =
      GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder().addCredentialOption(googleIdOption).build()
    scope.launch {
      try {
        val activity = context as? Activity
        if (activity == null) {
          onUnauthenticated()
          return@launch
        }
        val response = withTimeoutOrNull(2500L) { credentialManager.getCredential(activity, request) }
        val cred = response?.credential
        if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
          val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
          Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
          onAuthSuccess()
        } else {
          onUnauthenticated()
        }
      } catch (_: NoCredentialException) {
        onUnauthenticated()
      } catch (e: Exception) {
        Log.d(TAG, "Silent auto sign-in skipped: ${e.message}")
        onUnauthenticated()
      }
    }
  }

  /**
   * Interactive Google Sign-In / Registration using Jetpack CredentialManager (GetSignInWithGoogleOption).
   * Automatically falls back to Firebase's Google OAuth provider flow if Play Services rejects
   * the native token (for example due to an unregistered APK signing SHA-1 or Play Services reauth error).
   */
  fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {},
  ) {
    val activity = context as? Activity
    if (activity == null) {
      onAuthError("Unable to launch Google Sign-In from this context.")
      return
    }
    val clientId = resolveWebClientId(context)
    if (clientId == null) {
      signInWithGoogleBrowser(activity, onAuthSuccess, onAuthError, scope)
      return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(signInOption).build()
    scope.launch {
      try {
        val cred = credentialManager.getCredential(activity, request).credential
        if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
          val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
          Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
          onAuthSuccess()
        } else {
          onAuthError("Unexpected credential type received from Google Sign-In.")
        }
      } catch (e: NoCredentialException) {
        Log.w(TAG, "No Credential Manager Google credential; launching Firebase Google OAuth.", e)
        launchGoogleBrowserOAuth(activity, onAuthSuccess, onAuthError)
      } catch (e: GetCredentialCancellationException) {
        Log.w(TAG, "Credential Manager cancelled/failed: ${e.message}", e)
        if (shouldAutoFallbackToWebOAuth(context, e.message)) {
          launchGoogleBrowserOAuth(activity, onAuthSuccess, onAuthError)
        } else {
          onAuthCancelled()
        }
      } catch (e: Exception) {
        Log.e(TAG, "Credential Manager Google Sign-In failed; trying Google OAuth fallback", e)
        launchGoogleBrowserOAuth(activity, onAuthSuccess, onAuthError)
      }
    }
  }

  /**
   * Direct Firebase Google OAuth sign-in via Custom Tabs (same Google account & Firebase UID).
   */
  fun signInWithGoogleBrowser(
    context: Context,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
  ) {
    val activity = context as? Activity
    if (activity == null) {
      onAuthError("Unable to launch Google Sign-In from this context.")
      return
    }
    scope.launch { launchGoogleBrowserOAuth(activity, onAuthSuccess, onAuthError) }
  }

  private suspend fun launchGoogleBrowserOAuth(
    activity: Activity,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
  ) {
    try {
      val auth = Firebase.auth
      val pending = auth.pendingAuthResult
      if (pending != null) {
        pending.await()
        onAuthSuccess()
        return
      }
      val provider =
        OAuthProvider.newBuilder("google.com")
          .addCustomParameter("prompt", "select_account")
          .build()
      auth.startActivityForSignInWithProvider(activity, provider).await()
      onAuthSuccess()
    } catch (e: Exception) {
      Log.e(TAG, "Google OAuth browser sign-in failed", e)
      onAuthError(e.localizedMessage ?: "Google Sign-In failed. Please try again.")
    }
  }

  /**
   * Clears Credential Manager state and signs out of Firebase Auth inside NonCancellable
   * so active UI unmount cannot interrupt cleanup.
   */
  fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {},
  ) {
    scope.launch {
      withContext(NonCancellable) {
        try {
          credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (e: Exception) {
          Log.w(TAG, "Failed to clear credential state: ${e.message}")
        } finally {
          Firebase.auth.signOut()
          onSignOutComplete()
        }
      }
    }
  }
}
