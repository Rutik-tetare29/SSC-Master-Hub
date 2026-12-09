package com.example.data

import com.google.firebase.Timestamp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Converts between the SSC Master Preparation Hub JSON state (`S`) and native Firestore Maps/Lists
 * without storing JSON strings inside Firestore documents.
 */
object HubJsonCodec {
  const val BUCKET_TOPICS = "topics"
  val ARRAY_BUCKETS =
    listOf("tasks", "sessions", "attempts", "errors", "mocks", "revs", "ca", "notes", "customQ")
  val ALL_BUCKETS = listOf(BUCKET_TOPICS) + ARRAY_BUCKETS

  fun defaultProfileMap(displayName: String = ""): Map<String, Any?> =
    mapOf(
      "name" to displayName.take(40),
      "year" to "2026–2027",
      "hours" to 4L,
      "level" to "Beginner",
      "lang" to "English",
      "support" to "Hindi",
      "goal" to "Complete the syllabus, improve accuracy and speed, and become exam-ready.",
      "exams" to listOf("cgl"),
      "active" to "cgl",
      "theme" to "system",
      "startTime" to "07:00",
      "autoPlan" to true,
      "onboarded" to false,
      "schedule" to emptyList<Any>(),
      "intervals" to listOf(0L, 1L, 3L, 7L, 15L, 30L),
      "weights" to
        mapOf(
          "syl" to 30L,
          "prac" to 15L,
          "acc" to 15L,
          "mock" to 20L,
          "rev" to 10L,
          "cons" to 10L,
        ),
      "dailyGoal" to 4L,
    )

  fun defaultUiMap(): Map<String, Any?> =
    mapOf("grp" to mapOf("subjects" to true, "plan" to true, "lib" to true), "sx" to "")

  fun defaultSylMap(): Map<String, Any?> =
    mapOf("ov" to emptyMap<String, Any?>(), "add" to emptyList<Any>())

  data class ParsedHubState(
    val schemaVersion: Long,
    val profile: Map<String, Any?>,
    val ui: Map<String, Any?>,
    val bookmarks: List<String>,
    val ach: Map<String, Any?>,
    val genDays: Map<String, Any?>,
    val examEdits: Map<String, Any?>,
    val syl: Map<String, Any?>,
    val qstat: Map<String, Any?>,
    val topicsEntries: Map<String, Any?>,
    val arrayBuckets: Map<String, List<Map<String, Any?>>>,
  )

  fun parseStateJson(stateJson: String): ParsedHubState {
    val root = JSONObject(stateJson)
    val schemaVersion = (root.optInt("v", 1).coerceIn(1, 10)).toLong()
    val profile =
      (root.optJSONObject("profile")?.let { jsonObjectToMap(it) }) ?: defaultProfileMap()
    val ui = (root.optJSONObject("ui")?.let { jsonObjectToMap(it) }) ?: defaultUiMap()
    val bookmarks =
      (root.optJSONArray("bookmarks")?.let { arr ->
        buildList {
          val limit = minOf(arr.length(), 500)
          for (i in 0 until limit) {
            val v = arr.optString(i, "")
            if (v.isNotEmpty()) add(v)
          }
        }
      }) ?: emptyList()
    val ach = root.optJSONObject("ach")?.let { jsonObjectToMap(it) } ?: emptyMap()
    val genDays = root.optJSONObject("genDays")?.let { jsonObjectToMap(it) } ?: emptyMap()
    val examEdits = root.optJSONObject("examEdits")?.let { jsonObjectToMap(it) } ?: emptyMap()
    val syl = root.optJSONObject("syl")?.let { jsonObjectToMap(it) } ?: defaultSylMap()
    val qstat = root.optJSONObject("qstat")?.let { jsonObjectToMap(it) } ?: emptyMap()
    val topicsEntries = root.optJSONObject("topics")?.let { jsonObjectToMap(it) } ?: emptyMap()

    val arrayBuckets =
      ARRAY_BUCKETS.associateWith { key ->
        val arr = root.optJSONArray(key)
        if (arr == null) {
          emptyList()
        } else {
          buildList {
            val limit = minOf(arr.length(), 2000)
            for (i in 0 until limit) {
              val item = arr.optJSONObject(i)
              if (item != null) {
                add(jsonObjectToMap(item))
              }
            }
          }
        }
      }

    return ParsedHubState(
      schemaVersion = schemaVersion,
      profile = profile,
      ui = ui,
      bookmarks = bookmarks,
      ach = ach,
      genDays = genDays,
      examEdits = examEdits,
      syl = syl,
      qstat = qstat,
      topicsEntries = topicsEntries,
      arrayBuckets = arrayBuckets,
    )
  }

  fun assembleStateJson(
    accountData: Map<String, Any?>?,
    buckets: Map<String, Map<String, Any?>>,
    fallbackDisplayName: String = "",
  ): String {
    val root = JSONObject()
    val version = (accountData?.get("schemaVersion") as? Number)?.toInt() ?: 1
    root.put("v", version)

    val profileMap =
      asStringMap(accountData?.get("profile")) ?: defaultProfileMap(fallbackDisplayName)
    root.put("profile", mapToJsonObject(profileMap))

    val uiMap = asStringMap(accountData?.get("ui")) ?: defaultUiMap()
    root.put("ui", mapToJsonObject(uiMap))

    val bookmarksList = (accountData?.get("bookmarks") as? List<*>) ?: emptyList<Any>()
    root.put("bookmarks", listToJsonArray(bookmarksList))

    root.put("ach", mapToJsonObject(asStringMap(accountData?.get("ach")) ?: emptyMap()))
    root.put("genDays", mapToJsonObject(asStringMap(accountData?.get("genDays")) ?: emptyMap()))
    root.put(
      "examEdits",
      mapToJsonObject(asStringMap(accountData?.get("examEdits")) ?: emptyMap()),
    )
    root.put("syl", mapToJsonObject(asStringMap(accountData?.get("syl")) ?: defaultSylMap()))
    root.put("qstat", mapToJsonObject(asStringMap(accountData?.get("qstat")) ?: emptyMap()))

    val topicsDoc = buckets[BUCKET_TOPICS]
    val topicsEntries = asStringMap(topicsDoc?.get("entries")) ?: emptyMap()
    root.put("topics", mapToJsonObject(topicsEntries))

    for (bucketKey in ARRAY_BUCKETS) {
      val bucketDoc = buckets[bucketKey]
      val itemsList = (bucketDoc?.get("items") as? List<*>) ?: emptyList<Any>()
      root.put(bucketKey, listToJsonArray(itemsList))
    }

    return root.toString()
  }

  fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
    val result = LinkedHashMap<String, Any?>(obj.length())
    val keys = obj.keys()
    while (keys.hasNext()) {
      val key = keys.next()
      result[key] = jsonValueToFirestore(obj.opt(key))
    }
    return result
  }

  private fun jsonArrayToList(arr: JSONArray): List<Any?> {
    val result = ArrayList<Any?>(arr.length())
    for (i in 0 until arr.length()) {
      result.add(jsonValueToFirestore(arr.opt(i)))
    }
    return result
  }

  private fun jsonValueToFirestore(value: Any?): Any? =
    when (value) {
      null,
      JSONObject.NULL -> null
      is JSONObject -> jsonObjectToMap(value)
      is JSONArray -> jsonArrayToList(value)
      is Int -> value.toLong()
      is Long -> value
      is Double -> if (value.isNaN() || value.isInfinite()) 0.0 else value
      is Float -> value.toDouble()
      is Boolean -> value
      is String -> value
      else -> value.toString()
    }

  fun mapToJsonObject(map: Map<String, Any?>): JSONObject {
    val obj = JSONObject()
    for ((k, v) in map) {
      obj.put(k, firestoreValueToJson(v))
    }
    return obj
  }

  private fun listToJsonArray(list: List<*>): JSONArray {
    val arr = JSONArray()
    for (item in list) {
      arr.put(firestoreValueToJson(item))
    }
    return arr
  }

  private fun firestoreValueToJson(value: Any?): Any =
    when (value) {
      null -> JSONObject.NULL
      is Map<*, *> -> {
        val typed = LinkedHashMap<String, Any?>()
        for ((k, v) in value) {
          if (k is String) typed[k] = v
        }
        mapToJsonObject(typed)
      }
      is List<*> -> listToJsonArray(value)
      is Timestamp -> value.toDate().time
      is Number,
      is Boolean,
      is String -> value
      else -> value.toString()
    }

  private fun asStringMap(value: Any?): Map<String, Any?>? {
    val raw = value as? Map<*, *> ?: return null
    val out = LinkedHashMap<String, Any?>(raw.size)
    for ((k, v) in raw) {
      if (k is String) out[k] = v
    }
    return out
  }
}
