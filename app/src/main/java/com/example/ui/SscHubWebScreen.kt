package com.example.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.SyncBannerState
import com.example.data.SyncedHubSnapshot
import com.example.data.UiState
import org.json.JSONObject

private const val HUB_ASSET_URL = "file:///android_asset/index.html"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SscHubWebScreen(
  viewModel: SscHubViewModel,
  onSignOutRequested: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val uiState by viewModel.hubState.collectAsStateWithLifecycle()
  val isNewAccount by viewModel.isNewAccount.collectAsStateWithLifecycle()
  val syncBanner by viewModel.syncBanner.collectAsStateWithLifecycle()

  var webReady by remember { mutableStateOf(false) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var lastPushedState by remember { mutableStateOf<String?>(null) }
  var pendingFileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
  var pendingExportJson by remember { mutableStateOf<String?>(null) }
  val mainHandler = remember { Handler(Looper.getMainLooper()) }

  val importFileLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      val callback = pendingFileChooserCallback
      pendingFileChooserCallback = null
      callback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
    }

  val exportFileLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
      val content = pendingExportJson
      pendingExportJson = null
      if (uri != null && content != null) {
        val result =
          runCatching {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
              stream.write(content.toByteArray(Charsets.UTF_8))
              stream.flush()
            } ?: error("Unable to open destination file.")
          }
        val msg =
          if (result.isSuccess) "Backup file saved."
          else "Could not save backup: ${result.exceptionOrNull()?.localizedMessage ?: "write error"}"
        webViewRef?.evaluateJavascript(
          "if (window.__sscToast) { window.__sscToast(${JSONObject.quote(msg)}); }",
          null,
        )
      }
    }

  fun pushSnapshotToWeb(wv: WebView, snapshot: SyncedHubSnapshot, isNew: Boolean) {
    if (viewModel.shouldIgnoreSnapshot(snapshot, hasHydratedOnce = lastPushedState != null)) {
      return
    }
    lastPushedState = snapshot.stateJson
    viewModel.acceptRemoteSnapshot(snapshot.stateJson)
    val projectId =
      runCatching { com.google.firebase.FirebaseApp.getInstance().options.projectId }.getOrNull()
        .orEmpty()
    val userJson =
      JSONObject()
        .apply {
          put("uid", snapshot.userId)
          put("email", snapshot.email)
          put("displayName", snapshot.displayName)
          put("photoUrl", snapshot.photoUrl ?: JSONObject.NULL)
          put("isNewAccount", isNew)
          put("projectId", projectId)
          put("databaseId", snapshot.databaseId)
        }
        .toString()
    val payload =
      JSONObject()
        .apply {
          put("user", JSONObject(userJson))
          put("state", JSONObject(snapshot.stateJson))
        }
        .toString()
    val quotedPayload = JSONObject.quote(payload)
    wv.evaluateJavascript(
      "if (window.__sscReceiveCloudState) { window.__sscReceiveCloudState($quotedPayload); }",
      null,
    )
  }

  fun pushSyncStatusToWeb(wv: WebView, status: SyncBannerState) {
    val (code, msg) =
      when (status) {
        SyncBannerState.Idle -> "idle" to ""
        SyncBannerState.Saving -> "saving" to "Saving…"
        SyncBannerState.Synced -> "synced" to "Cloud synced"
        is SyncBannerState.Error -> "error" to status.message
      }
    wv.evaluateJavascript(
      "if (window.__sscReceiveSyncStatus) { window.__sscReceiveSyncStatus(${JSONObject.quote(code)}, ${JSONObject.quote(msg)}); }",
      null,
    )
  }

  // Push cloud state into the existing SSC Master Hub HTML once ready and on any remote update
  LaunchedEffect(webReady, uiState, isNewAccount) {
    val wv = webViewRef ?: return@LaunchedEffect
    val success = uiState as? UiState.Success ?: return@LaunchedEffect
    if (webReady) {
      pushSnapshotToWeb(wv, success.data, isNewAccount == true)
    }
  }

  LaunchedEffect(webReady, syncBanner) {
    val wv = webViewRef ?: return@LaunchedEffect
    if (webReady) {
      pushSyncStatusToWeb(wv, syncBanner)
    }
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshFromServer()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  BackHandler(enabled = webViewRef != null) {
    val wv = webViewRef ?: return@BackHandler
    wv.evaluateJavascript(
      "(function(){ return window.__sscNavigateBack ? window.__sscNavigateBack() : 'exit'; })()"
    ) { result ->
      if (result?.contains("exit") == true) {
        (context as? Activity)?.finish()
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      pendingFileChooserCallback?.onReceiveValue(null)
      pendingFileChooserCallback = null
      pendingExportJson = null
      webViewRef?.apply {
        removeJavascriptInterface("AndroidBridge")
        stopLoading()
        destroy()
      }
      webViewRef = null
    }
  }

  Surface(
    modifier = modifier.fillMaxSize(),
    color = MaterialTheme.colorScheme.background,
  ) {
    Box(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
      AndroidView(
        modifier = Modifier.fillMaxSize().testTag("ssc_hub_webview"),
        factory = { ctx ->
          WebView(ctx).apply {
            layoutParams =
              ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              )
            isFocusable = true
            isFocusableInTouchMode = true
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = false
            settings.textZoom = 100
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false

            webChromeClient =
              object : WebChromeClient() {
                override fun onShowFileChooser(
                  webView: WebView?,
                  filePathCallback: ValueCallback<Array<Uri>>?,
                  fileChooserParams: FileChooserParams?,
                ): Boolean {
                  if (filePathCallback == null) return false
                  pendingFileChooserCallback?.onReceiveValue(null)
                  pendingFileChooserCallback = filePathCallback
                  return runCatching {
                    importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    true
                  }.getOrElse {
                    pendingFileChooserCallback = null
                    filePathCallback.onReceiveValue(null)
                    false
                  }
                }
              }

            webViewClient =
              object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                  super.onPageFinished(view, url)
                  if (url?.startsWith("file:///android_asset/") == true && !webReady) {
                    webReady = true
                  }
                }

                override fun shouldOverrideUrlLoading(
                  view: WebView?,
                  request: WebResourceRequest?,
                ): Boolean {
                  val targetUri = request?.url ?: return true
                  val urlStr = targetUri.toString()
                  if (urlStr.startsWith("file:///android_asset/")) {
                    return false
                  }
                  if (targetUri.scheme == "https" || targetUri.scheme == "http") {
                    runCatching {
                      context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urlStr)))
                    }
                  }
                  return true
                }
              }

            addJavascriptInterface(
              object {
                @JavascriptInterface fun isAndroidHost(): Boolean = true

                @JavascriptInterface
                fun onWebAppReady() {
                  mainHandler.post {
                    if (url?.startsWith("file:///android_asset/") == true) {
                      webReady = true
                    }
                  }
                }

                @JavascriptInterface
                fun saveCloudState(stateJson: String?) {
                  if (stateJson.isNullOrBlank()) return
                  mainHandler.post {
                    if (url?.startsWith("file:///android_asset/") == true) {
                      lastPushedState = stateJson
                      viewModel.persistStateFromWeb(stateJson)
                    }
                  }
                }

                @JavascriptInterface
                fun exportBackup(fileName: String?, jsonContent: String?) {
                  if (jsonContent.isNullOrBlank()) return
                  mainHandler.post {
                    if (url?.startsWith("file:///android_asset/") == true) {
                      val safeName =
                        fileName
                          ?.trim()
                          ?.takeIf { it.isNotEmpty() && it.endsWith(".json") }
                          ?: "ssc-hub-backup.json"
                      pendingExportJson = jsonContent
                      runCatching { exportFileLauncher.launch(safeName) }
                        .onFailure { pendingExportJson = null }
                    }
                  }
                }

                @JavascriptInterface
                fun forceSync() {
                  mainHandler.post {
                    if (url?.startsWith("file:///android_asset/") == true) {
                      viewModel.refreshFromServer()
                    }
                  }
                }

                @JavascriptInterface
                fun requestLogout() {
                  mainHandler.post {
                    if (url?.startsWith("file:///android_asset/") == true) {
                      onSignOutRequested()
                    }
                  }
                }
              },
              "AndroidBridge",
            )

            loadUrl(HUB_ASSET_URL)
            webViewRef = this
          }
        },
      )

      // Branded loading screen until initial cloud snapshot is hydrated into the Hub
      if (uiState is UiState.Loading || !webReady) {
        StartupSplashScreen(
          statusText = "Loading your SSC Master Hub…",
          subText = "Syncing your syllabus, planner, and progress from Cloud Firestore",
          modifier = Modifier.fillMaxSize().testTag("hub_loading_overlay"),
        )
      }

      // Non-crashing Firestore error recovery view
      val errorState = uiState as? UiState.Error
      if (errorState != null) {
        Surface(
          modifier =
            Modifier.align(Alignment.BottomCenter)
              .fillMaxWidth()
              .padding(16.dp)
              .testTag("firestore_error_banner"),
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 4.dp,
          shadowElevation = 6.dp,
        ) {
          Column(modifier = Modifier.padding(16.dp)) {
            Text(
              text = "Cloud Sync Issue",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(4.dp))
            Text(
              text = errorState.message,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(onClick = onSignOutRequested) { Text("Sign out") }
              Spacer(Modifier.width(4.dp))
              Button(
                onClick = { viewModel.retrySync() },
                modifier = Modifier.testTag("firestore_retry_button"),
              ) {
                Text("Retry")
              }
            }
          }
        }
      }
    }
  }
}
