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
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.tasks.await

class SscHubRepository(
  private val db: FirebaseFirestore,
  private val auth: FirebaseAuth = Firebase.auth,
  private val databaseId: String = "",
) {
  constructor(
    context: Context
  ) : this(
    db =
      FirebaseFirestore.getInstance(
        context.applicationContext.getString(R.string.firestore_database_id)
      ),
    databaseId = context.applicationContext.getString(R.string.firestore_database_id),
  )

  private val knownExistingUsers: MutableSet<String> =
    java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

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
      val safeDisplayName =
        displayName.ifBlank { safeEmail.substringBefore("@").ifBlank { "Student" } }.take(120)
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
        knownExistingUsers.add(uid)
        Result.success(true)
      } else {
        knownExistingUsers.add(uid)
        val existingEmail = snapshot.getString("email") ?: ""
        val existingName = snapshot.getString("displayName") ?: ""
        val existingPhoto = snapshot.getString("photoUrl")
        if (
          existingEmail != safeEmail ||
            existingName != safeDisplayName ||
            (safePhotoUrl != null && existingPhoto != safePhotoUrl)
        ) {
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
   * Fetches the latest user state directly from the Firestore server (falling back to cache only
   * if offline) so changes made on Web are always visible immediately on launch, resume, or refresh.
   */
  suspend fun fetchLatestFromServer(
    userId: String,
    email: String,
    displayName: String,
    photoUrl: String?,
  ): Result<SyncedHubSnapshot> {
    val path = "users/$userId/hub_data"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Signed-in user mismatch; refusing cross-user fetch." }
      val userDocRef = db.collection("users").document(uid)
      val bucketsColRef = userDocRef.collection("hub_data")

      val userSnap =
        try {
          userDocRef.get(com.google.firebase.firestore.Source.SERVER).await()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          userDocRef.get().await()
        }
      val bucketsSnap =
        try {
          bucketsColRef.get(com.google.firebase.firestore.Source.SERVER).await()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          bucketsColRef.get().await()
        }

      Result.success(
        buildSyncedSnapshot(
          uid = uid,
          email = email,
          displayName = displayName,
          photoUrl = photoUrl,
          userSnap = userSnap,
          bucketsSnap = bucketsSnap,
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      Result.failure(e)
    }
  }

  private fun buildSyncedSnapshot(
    uid: String,
    email: String,
    displayName: String,
    photoUrl: String?,
    userSnap: DocumentSnapshot,
    bucketsSnap: com.google.firebase.firestore.QuerySnapshot,
  ): SyncedHubSnapshot {
    if (userSnap.exists()) {
      knownExistingUsers.add(uid)
    }
    val accountData = userSnap.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    val bucketMap = LinkedHashMap<String, Map<String, Any?>>()
    val liveKeys = HashSet<String>()
    for (doc in bucketsSnap.documents) {
      val cacheKey = "$uid/${doc.id}"
      liveKeys.add(cacheKey)
      knownExistingBuckets.add(cacheKey)
      val data = doc.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      if (data != null) {
        bucketMap[doc.id] = data
      }
    }
    val prefix = "$uid/"
    knownExistingBuckets.removeAll { it.startsWith(prefix) && it !in liveKeys }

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
    val pendingWrites =
      userSnap.metadata.hasPendingWrites() || bucketsSnap.metadata.hasPendingWrites()
    return SyncedHubSnapshot(
      userId = uid,
      email = userSnap.getString("email") ?: email,
      displayName = userSnap.getString("displayName") ?: displayName,
      photoUrl = userSnap.getString("photoUrl") ?: photoUrl,
      stateJson = assembledJson,
      hasExistingAccount = userSnap.exists(),
      lastSyncedAtMillis = updatedTs,
      hasPendingWrites = pendingWrites,
      databaseId = databaseId,
    )
  }

  /**
   * Real-time snapshot observation of `/users/{userId}` and `/users/{userId}/hub_data`.
   * Performs an initial server-authoritative fetch first so Android never hydrates stale disk
   * cache over newer Web edits, then streams live server-confirmed updates.
   */
  fun observeUserHubState(
    userId: String,
    email: String,
    displayName: String,
    photoUrl: String?,
  ): Flow<SyncedHubSnapshot> = flow {
    val uid = requireUserId()
    check(uid == userId) { "Signed-in user mismatch; refusing cross-user observation." }

    var emittedServerSnapshot = false
    val initialServer =
      fetchLatestFromServer(
        userId = uid,
        email = email,
        displayName = displayName,
        photoUrl = photoUrl,
      )
    initialServer.getOrNull()?.let { snap ->
      emittedServerSnapshot = true
      emit(snap)
    }

    val userDocRef = db.collection("users").document(uid)
    val bucketsColRef = userDocRef.collection("hub_data")

    val combinedFlow =
      combine(
        userDocRef.snapshots(MetadataChanges.INCLUDE),
        bucketsColRef.snapshots(MetadataChanges.INCLUDE),
      ) { userSnap, bucketsSnap ->
        val bothFromCache = userSnap.metadata.isFromCache && bucketsSnap.metadata.isFromCache
        if (emittedServerSnapshot && bothFromCache) {
          null
        } else {
          if (!bothFromCache) emittedServerSnapshot = true
          buildSyncedSnapshot(
            uid = uid,
            email = email,
            displayName = displayName,
            photoUrl = photoUrl,
            userSnap = userSnap,
            bucketsSnap = bucketsSnap,
          )
        }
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

    combinedFlow.collect { snap ->
      if (snap != null) emit(snap)
    }
  }

  /**
   * Atomically persists changes from the SSC Hub web state into `/users/{userId}` and only modified
   * `/users/{userId}/hub_data/{bucketId}` documents using a Firestore WriteBatch.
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

      suspend fun commitAtomicBatch(forceExistenceCheck: Boolean) {
        val batch = db.batch()
        var opCount = 0
        val createdBuckets = mutableListOf<String>()
        var createdUser = false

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
          activePath = "users/$uid"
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
          val userExists =
            if (!forceExistenceCheck && knownExistingUsers.contains(uid)) {
              true
            } else {
              userDocRef.get().await().exists().also { exists ->
                if (exists) knownExistingUsers.add(uid) else knownExistingUsers.remove(uid)
              }
            }
          if (userExists) {
            batch.update(userDocRef, accountUpdate)
          } else {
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
            batch.set(userDocRef, createPayload)
            createdUser = true
          }
          opCount++
        }

        // Topics map bucket
        val topicsCacheKey = "$uid/${HubJsonCodec.BUCKET_TOPICS}"
        if (previousParsed == null || previousParsed.topicsEntries != parsed.topicsEntries) {
          if (parsed.topicsEntries.isNotEmpty() || knownExistingBuckets.contains(topicsCacheKey)) {
            activePath = "users/$uid/hub_data/${HubJsonCodec.BUCKET_TOPICS}"
            val bucketRef = userDocRef.collection("hub_data").document(HubJsonCodec.BUCKET_TOPICS)
            val exists =
              if (!forceExistenceCheck && knownExistingBuckets.contains(topicsCacheKey)) {
                true
              } else {
                bucketRef.get().await().exists().also { ex ->
                  if (ex) knownExistingBuckets.add(topicsCacheKey)
                  else knownExistingBuckets.remove(topicsCacheKey)
                }
              }
            if (exists) {
              batch.update(
                bucketRef,
                mapOf(
                  "entries" to parsed.topicsEntries,
                  "updatedAt" to FieldValue.serverTimestamp(),
                ),
              )
            } else {
              batch.set(
                bucketRef,
                mapOf<String, Any>(
                  "userId" to uid,
                  "bucketType" to HubJsonCodec.BUCKET_TOPICS,
                  "entries" to parsed.topicsEntries,
                  "createdAt" to FieldValue.serverTimestamp(),
                  "updatedAt" to FieldValue.serverTimestamp(),
                ),
              )
              createdBuckets.add(topicsCacheKey)
            }
            opCount++
          }
        }

        // Array buckets
        for (bucketId in HubJsonCodec.ARRAY_BUCKETS) {
          val nextItems = parsed.arrayBuckets[bucketId].orEmpty()
          val prevItems = previousParsed?.arrayBuckets?.get(bucketId)
          val changed = previousParsed == null || prevItems != nextItems
          val cacheKey = "$uid/$bucketId"
          if (changed && (nextItems.isNotEmpty() || knownExistingBuckets.contains(cacheKey))) {
            activePath = "users/$uid/hub_data/$bucketId"
            val bucketRef = userDocRef.collection("hub_data").document(bucketId)
            val exists =
              if (!forceExistenceCheck && knownExistingBuckets.contains(cacheKey)) {
                true
              } else {
                bucketRef.get().await().exists().also { ex ->
                  if (ex) knownExistingBuckets.add(cacheKey)
                  else knownExistingBuckets.remove(cacheKey)
                }
              }
            if (exists) {
              batch.update(
                bucketRef,
                mapOf(
                  "items" to nextItems,
                  "updatedAt" to FieldValue.serverTimestamp(),
                ),
              )
            } else {
              batch.set(
                bucketRef,
                mapOf<String, Any>(
                  "userId" to uid,
                  "bucketType" to bucketId,
                  "items" to nextItems,
                  "createdAt" to FieldValue.serverTimestamp(),
                  "updatedAt" to FieldValue.serverTimestamp(),
                ),
              )
              createdBuckets.add(cacheKey)
            }
            opCount++
          }
        }

        if (opCount > 0) {
          batch.commit().await()
          if (createdUser) knownExistingUsers.add(uid)
          knownExistingBuckets.addAll(createdBuckets)
        }
      }

      try {
        commitAtomicBatch(forceExistenceCheck = false)
      } catch (e: FirebaseFirestoreException) {
        if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
          knownExistingUsers.remove(uid)
          knownExistingBuckets.removeAll { it.startsWith("$uid/") }
          commitAtomicBatch(forceExistenceCheck = true)
        } else {
          throw e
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
}
