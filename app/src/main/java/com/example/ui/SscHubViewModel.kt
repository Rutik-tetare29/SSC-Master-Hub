package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.HubJsonCodec
import com.example.data.SscHubRepository
import com.example.data.SyncBannerState
import com.example.data.SyncedHubSnapshot
import com.example.data.UiState
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(ExperimentalCoroutinesApi::class)
class SscHubViewModel(
  private val repository: SscHubRepository,
  private val currentUserId: String,
  private val email: String,
  private val displayName: String,
  private val photoUrl: String?,
) : ViewModel() {

  private val _isNewAccount = MutableStateFlow<Boolean?>(null)
  val isNewAccount: StateFlow<Boolean?> = _isNewAccount.asStateFlow()

  private val _syncBanner = MutableStateFlow<SyncBannerState>(SyncBannerState.Idle)
  val syncBanner: StateFlow<SyncBannerState> = _syncBanner.asStateFlow()

  private val retryTrigger = MutableStateFlow(0)
  private val saveMutex = Mutex()
  private val pendingLock = Any()
  private var pendingStateJson: String? = null
  private val activeLocalSaves = AtomicInteger(0)

  @Volatile private var lastPersistedParsed: HubJsonCodec.ParsedHubState? = null
  @Volatile private var lastPersistedJson: String? = null

  private val _manualRefreshSnapshot = MutableSharedFlow<SyncedHubSnapshot>(extraBufferCapacity = 1)

  fun retrySync() {
    _syncBanner.value = SyncBannerState.Idle
    retryTrigger.value += 1
  }

  fun refreshFromServer() {
    if (hasPendingLocalSave()) return
    viewModelScope.launch {
      val res =
        repository.fetchLatestFromServer(
          userId = currentUserId,
          email = email,
          displayName = displayName,
          photoUrl = photoUrl,
        )
      res.onSuccess { snap ->
        _manualRefreshSnapshot.tryEmit(snap)
        _syncBanner.value = SyncBannerState.Synced
      }
    }
  }

  val hubState: StateFlow<UiState<SyncedHubSnapshot>> =
    retryTrigger
      .flatMapLatest {
        flow {
          val initResult =
            repository.ensureUserAccountInitialized(
              userId = currentUserId,
              email = email,
              displayName = displayName,
              photoUrl = photoUrl,
            )
          val initError = initResult.exceptionOrNull()
          if (initError != null) {
            if (initError is CancellationException) throw initError
            val msg = initError.localizedMessage ?: "Failed to initialize cloud profile."
            _syncBanner.value = SyncBannerState.Error(msg)
            emit(UiState.Error(msg))
            return@flow
          }
          _isNewAccount.value = initResult.getOrDefault(false)

          val liveFlow =
            repository.observeUserHubState(
              userId = currentUserId,
              email = email,
              displayName = displayName,
              photoUrl = photoUrl,
            )

          emitAll(
            merge(liveFlow, _manualRefreshSnapshot)
              .map<SyncedHubSnapshot, UiState<SyncedHubSnapshot>> { snapshot ->
                if (lastPersistedParsed == null && snapshot.hasExistingAccount) {
                  runCatching { HubJsonCodec.parseStateJson(snapshot.stateJson) }
                    .onSuccess { lastPersistedParsed = it }
                }
                UiState.Success(snapshot)
              }
          )
        }
          .onStart { emit(UiState.Loading) }
          .catch { error ->
            val firestoreError =
              generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing user hub state", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to sync your SSC Hub data."))
          }
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = UiState.Loading,
      )

  fun hasPendingLocalSave(): Boolean =
    activeLocalSaves.get() > 0 || synchronized(pendingLock) { pendingStateJson != null }

  fun isEchoFromLocalSave(stateJson: String): Boolean {
    if (lastPersistedJson != null && lastPersistedJson == stateJson) return true
    val prev = lastPersistedParsed ?: return false
    val incoming = runCatching { HubJsonCodec.parseStateJson(stateJson) }.getOrNull() ?: return false
    return incoming == prev
  }

  /**
   * Decides whether an incoming Firestore snapshot should be skipped before pushing into WebView.
   * Prevents mid-save or latency-compensated snapshots from overwriting unsaved local edits while
   * allowing genuine remote updates (e.g., from Web) to hydrate cleanly.
   */
  fun shouldIgnoreSnapshot(snapshot: SyncedHubSnapshot, hasHydratedOnce: Boolean): Boolean {
    if (!hasHydratedOnce) return false
    if (hasPendingLocalSave()) return true
    if (snapshot.hasPendingWrites) return true
    return isEchoFromLocalSave(snapshot.stateJson)
  }

  /**
   * Updates the baseline parsed state whenever a genuine remote update (e.g., from Web) is applied
   * so future local edits diff accurately against the latest remote state.
   */
  fun acceptRemoteSnapshot(stateJson: String) {
    lastPersistedJson = stateJson
    runCatching { HubJsonCodec.parseStateJson(stateJson) }.onSuccess { lastPersistedParsed = it }
  }

  fun persistStateFromWeb(stateJson: String) {
    if (stateJson.isBlank()) return
    synchronized(pendingLock) {
      pendingStateJson = stateJson
      lastPersistedJson = stateJson
    }
    activeLocalSaves.incrementAndGet()
    viewModelScope.launch {
      try {
        saveMutex.withLock {
          while (true) {
            val nextJson =
              synchronized(pendingLock) {
                val json = pendingStateJson
                pendingStateJson = null
                json
              } ?: break

            val previousForDiff = lastPersistedParsed
            _syncBanner.value = SyncBannerState.Saving
            val result =
              repository.saveHubState(
                userId = currentUserId,
                email = email,
                displayName = displayName,
                photoUrl = photoUrl,
                stateJson = nextJson,
                previousParsed = previousForDiff,
              )
            result
              .onSuccess { parsed ->
                lastPersistedParsed = parsed
                _syncBanner.value = SyncBannerState.Synced
              }
              .onFailure { err ->
                _syncBanner.value =
                  SyncBannerState.Error(
                    err.localizedMessage ?: "Could not save changes to Cloud Firestore."
                  )
              }
          }
        }
      } finally {
        activeLocalSaves.decrementAndGet()
      }
    }
  }

  private companion object {
    const val TAG = "SscHubVM"
    const val STOP_TIMEOUT_MILLIS = 5000L
  }
}
