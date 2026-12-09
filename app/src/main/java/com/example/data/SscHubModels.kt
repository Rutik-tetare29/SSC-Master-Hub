package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserAccountDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val email: String = "",
  val displayName: String = "",
  val photoUrl: String? = null,
  val schemaVersion: Long = 1L,
  val profile: Map<String, Any?> = emptyMap(),
  val ui: Map<String, Any?> = emptyMap(),
  val bookmarks: List<String> = emptyList(),
  val ach: Map<String, Any?> = emptyMap(),
  val genDays: Map<String, Any?> = emptyMap(),
  val examEdits: Map<String, Any?> = emptyMap(),
  val syl: Map<String, Any?> = emptyMap(),
  val qstat: Map<String, Any?> = emptyMap(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class HubBucketDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val bucketType: String = "",
  val items: List<Map<String, Any?>>? = null,
  val entries: Map<String, Any?>? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

data class SyncedHubSnapshot(
  val userId: String,
  val email: String,
  val displayName: String,
  val photoUrl: String?,
  val stateJson: String,
  val hasExistingAccount: Boolean,
  val lastSyncedAtMillis: Long,
  val hasPendingWrites: Boolean = false,
  val databaseId: String = "",
)

sealed interface UiState<out T> {
  data object Loading : UiState<Nothing>

  data class Success<T>(val data: T) : UiState<T>

  data class Error(val message: String) : UiState<Nothing>
}

sealed interface SyncBannerState {
  data object Idle : SyncBannerState

  data object Saving : SyncBannerState

  data object Synced : SyncBannerState

  data class Error(val message: String) : SyncBannerState
}
