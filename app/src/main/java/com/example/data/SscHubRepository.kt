package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.tasks.await

class SscHubRepository(
  private val db: FirebaseFirestore,
  private val auth: FirebaseAuth = Firebase.auth,
) {
  constructor(
    context: Context
  ) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private val knownExistingBuckets: MutableSet<String> =
    java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

  private fun requireUserId(): String {
    val uid = auth.currentUser?.uid
    if (uid.isNullOrBlank()) {
      throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }
    return uid
  }

  /**
   * Ensures the user document exists in Firestore.
   * - First-time Google sign-in: creates `/users/{uid}` and returns Result.success(true).
   * - Returning Google sign-in: preserves existing data, refreshes auth metadata if needed,
   *   and returns Result.success(false).
   */
  suspend fun ensureUserAccountInitialized(
    userId: String,
    email: String,
    displayName: String,
    photoUrl: String?,
  ): Result<Boolean> {
    val path = "users/$userId"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch; refusing cross-user account access." }
      val safeEmail = email.take(254)
      val safeDisplayName = displayName.ifBlank { safeEmail.substringBefore("@").ifBlank { "Student" } }.take(120)
      val safePhotoUrl = photoUrl?.takeIf { it.isNotBlank() }?.take(500)

      val docRef = db.collection("users").document(uid)
      val snapshot = docRef.get().await()
      if (!snapshot.exists()) {
        val createPayload =
          buildMap<String, Any> {
            put("userId", uid)
            put("email", safeEmail)
            put("displayName", safeDisplayName)
            if (safePhotoUrl != null) put("photoUrl", safePhotoUrl)
            put("schemaVersion", 1L)
            put("profile", HubJsonCodec.defaultProfileMap(safeDisplayName))
            put("ui", HubJsonCodec.defaultUiMap())
            put("bookmarks", emptyList<String>())
            put("ach", emptyMap<String, Any>())
            put("genDays", emptyMap<String, Any>())
            put("examEdits", emptyMap<String, Any>())
            put("syl", HubJsonCodec.defaultSylMap())
            put("qstat", emptyMap<String, Any>())
            put("createdAt", FieldValue.serverTimestamp())
            put("updatedAt", FieldValue.serverTimestamp())
          }
        docRef.set(createPayload).await()
        Result.success(true)
      } else {
        val existingEmail = snapshot.getString("email") ?: ""
        val existingName = snapshot.getString("displayName") ?: ""
        val existingPhoto = snapshot.getString("photoUrl")
        if (existingEmail != safeEmail || existingName != safeDisplayName || existingPhoto != safePhotoUrl) {
          val updatePayload =
            buildMap<String, Any> {
              put("email", safeEmail)
              put("displayName", safeDisplayName)
              if (safePhotoUrl != null) put("photoUrl", safePhotoUrl)
              put("updatedAt", FieldValue.serverTimestamp())
            }
          docRef.update(updatePayload).await()
        }
        Result.success(false)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  /**
   * Real-time snapshot observation of `/users/{userId}` and `/users/{userId}/hub_data`.
   * Starts only for a verified authenticated user and uses ServerTimestampBehavior.ESTIMATE.
   */
  fun observeUserHubState(
    userId: String,
    email: String,
    displayName: String,
    photoUrl: String?,
  ): Flow<SyncedHubSnapshot> = flow {
    val uid = requireUserId()
    check(uid == userId) { "Signed-in user mismatch; refusing cross-user observation." }

    val userDocRef = db.collection("users").document(uid)
    val bucketsColRef = userDocRef.collection("hub_data")

    val combinedFlow =
      combine(userDocRef.snapshots(), bucketsColRef.snapshots()) { userSnap, bucketsSnap ->
        val accountData = userSnap.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        val bucketMap = LinkedHashMap<String, Map<String, Any?>>()
        for (doc in bucketsSnap.documents) {
          knownExistingBuckets.add("$uid/${doc.id}")
          val data = doc.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          if (data != null) {
            bucketMap[doc.id] = data
          }
        }
        val assembledJson =
          HubJsonCodec.assembleStateJson(
            accountData = accountData,
            buckets = bucketMap,
            fallbackDisplayName = displayName,
          )
        val updatedTs =
          userSnap
            .getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()
            ?.time ?: System.currentTimeMillis()
        SyncedHubSnapshot(
          userId = uid,
          email = userSnap.getString("email") ?: email,
          displayName = userSnap.getString("displayName") ?: displayName,
          photoUrl = userSnap.getString("photoUrl") ?: photoUrl,
          stateJson = assembledJson,
          hasExistingAccount = userSnap.exists(),
          lastSyncedAtMillis = updatedTs,
        )
      }.catch { error ->
        val firestoreError =
          generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
          handleFirestoreError(exceptionToLog, OperationType.LIST, "users/$uid/hub_data")
        }
        throw error
      }

    emitAll(combinedFlow)
  }

  /**
   * Persists changes from the SSC Hub web state into `/users/{userId}` and only modified
   * `/users/{userId}/hub_data/{bucketId}` documents using native Firestore Maps/Lists.
   */
  suspend fun saveHubState(
    userId: String,
    email: String,
    displayName: String,
    photoUrl: String?,
    stateJson: String,
    previousParsed: HubJsonCodec.ParsedHubState?,
  ): Result<HubJsonCodec.ParsedHubState> {
    var activePath = "users/$userId"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
      require(stateJson.isNotBlank()) { "State payload must not be blank." }

      val parsed = HubJsonCodec.parseStateJson(stateJson)
      val userDocRef = db.collection("users").document(uid)

      val accountChanged =
        previousParsed == null ||
          previousParsed.profile != parsed.profile ||
          previousParsed.ui != parsed.ui ||
          previousParsed.bookmarks != parsed.bookmarks ||
          previousParsed.ach != parsed.ach ||
          previousParsed.genDays != parsed.genDays ||
          previousParsed.examEdits != parsed.examEdits ||
          previousParsed.syl != parsed.syl ||
          previousParsed.qstat != parsed.qstat

      if (accountChanged) {
        val accountUpdate =
          mapOf<String, Any>(
            "schemaVersion" to parsed.schemaVersion,
            "profile" to parsed.profile,
            "ui" to parsed.ui,
            "bookmarks" to parsed.bookmarks,
            "ach" to parsed.ach,
            "genDays" to parsed.genDays,
            "examEdits" to parsed.examEdits,
            "syl" to parsed.syl,
            "qstat" to parsed.qstat,
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        try {
          userDocRef.update(accountUpdate).await()
        } catch (e: FirebaseFirestoreException) {
          if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
            val safeEmail = email.take(254)
            val safeDisplayName =
              displayName.ifBlank { safeEmail.substringBefore("@").ifBlank { "Student" } }.take(120)
            val safePhotoUrl = photoUrl?.takeIf { it.isNotBlank() }?.take(500)
            val createPayload =
              buildMap<String, Any> {
                put("userId", uid)
                put("email", safeEmail)
                put("displayName", safeDisplayName)
                if (safePhotoUrl != null) put("photoUrl", safePhotoUrl)
                putAll(accountUpdate)
                put("createdAt", FieldValue.serverTimestamp())
              }
            userDocRef.set(createPayload).await()
          } else {
            throw e
          }
        }
      }

      // Topics map bucket
      if (previousParsed == null || previousParsed.topicsEntries != parsed.topicsEntries) {
        if (parsed.topicsEntries.isNotEmpty() || knownExistingBuckets.contains("$uid/${HubJsonCodec.BUCKET_TOPICS}")) {
          activePath = "users/$uid/hub_data/${HubJsonCodec.BUCKET_TOPICS}"
          upsertBucket(
            uid = uid,
            bucketId = HubJsonCodec.BUCKET_TOPICS,
            fieldName = "entries",
            fieldValue = parsed.topicsEntries,
          )
        }
      }

      // Array buckets
      for (bucketId in HubJsonCodec.ARRAY_BUCKETS) {
        val nextItems = parsed.arrayBuckets[bucketId].orEmpty()
        val prevItems = previousParsed?.arrayBuckets?.get(bucketId)
        val changed = previousParsed == null || prevItems != nextItems
        if (changed && (nextItems.isNotEmpty() || knownExistingBuckets.contains("$uid/$bucketId"))) {
          activePath = "users/$uid/hub_data/$bucketId"
          upsertBucket(
            uid = uid,
            bucketId = bucketId,
            fieldName = "items",
            fieldValue = nextItems,
          )
        }
      }

      Result.success(parsed)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, activePath)
      Result.failure(e)
    }
  }

  private suspend fun upsertBucket(
    uid: String,
    bucketId: String,
    fieldName: String,
    fieldValue: Any,
  ) {
    val docRef = db.collection("users").document(uid).collection("hub_data").document(bucketId)
    val cacheKey = "$uid/$bucketId"
    if (knownExistingBuckets.contains(cacheKey)) {
      try {
        docRef
          .update(
            mapOf(
              fieldName to fieldValue,
              "updatedAt" to FieldValue.serverTimestamp(),
            )
          )
          .await()
        return
      } catch (e: FirebaseFirestoreException) {
        if (e.code != FirebaseFirestoreException.Code.NOT_FOUND) throw e
        knownExistingBuckets.remove(cacheKey)
      }
    }

    val existing = docRef.get().await()
    if (existing.exists()) {
      docRef
        .update(
          mapOf(
            fieldName to fieldValue,
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        )
        .await()
    } else {
      val createPayload =
        mapOf<String, Any>(
          "userId" to uid,
          "bucketType" to bucketId,
          fieldName to fieldValue,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        )
      docRef.set(createPayload).await()
    }
    knownExistingBuckets.add(cacheKey)
  }
}
