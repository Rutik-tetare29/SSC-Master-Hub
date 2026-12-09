package com.example

import com.example.data.HubJsonCodec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HubJsonCodecTest {

  @Test
  fun `parse and reassemble preserves all buckets dotted topic keys nested byExam isolation and null fields`() {
    val rawJson =
      """
      {
        "v": 1,
        "profile": {
          "name": "Aarav",
          "year": "2026–2027",
          "hours": 6,
          "level": "Intermediate",
          "exams": ["cgl", "chsl"],
          "active": "cgl",
          "theme": "dark",
          "onboarded": true,
          "intervals": [0, 1, 3, 7, 15, 30],
          "weights": {"syl": 30, "prac": 15, "acc": 15, "mock": 20, "rev": 10, "cons": 10},
          "dailyGoal": 5
        },
        "topics": {
          "qa.arithmetic.percentage": {
            "status": 2,
            "studyDate": "2026-04-01",
            "doneDate": "2026-04-02",
            "notes": "Mastered successive percentage",
            "diff": null,
            "imp": null,
            "byExam": {
              "cgl": {"diff": "Hard", "imp": "Low"},
              "chsl": {"diff": "Easy", "imp": "High"},
              "all": {"diff": "Medium", "imp": "Medium"}
            }
          }
        },
        "tasks": [{"id": "t1", "title": "Solve 30 Quant PYQs", "done": true}],
        "sessions": [{"id": "s1", "min": 45, "subj": "qa"}],
        "attempts": [{"id": "a1", "subj": "qa", "n": 25, "c": 22}],
        "errors": [{"id": "e1", "subj": "eng", "q": "Idioms confusion"}],
        "mocks": [{"id": "m1", "exam": "cgl", "score": 154.5, "max": 200}],
        "revs": [{"id": "r1", "tid": "qa.arithmetic.percentage", "done": false}],
        "ca": [{"id": "c1", "date": "2026-04-01", "cat": "Economy", "text": "RBI policy"}],
        "notes": [{"id": "n1", "title": "Trigonometry Sheet", "body": "sin^2+cos^2=1", "pin": true}],
        "customQ": [{"id": "q1", "subj": "qa", "q": "2+2?", "o": ["3", "4", "5", "6"], "a": 1}],
        "bookmarks": ["qa.arithmetic.percentage"],
        "examEdits": {"cgl": {"date": "2026-09-15", "pri": "Very High"}},
        "genDays": {"2026-04-01": true},
        "ach": {"first_topic": "2026-04-01"},
        "ui": {"grp": {"subjects": true, "plan": true, "lib": false}},
        "qstat": {"b0": {"ok": 2, "no": 0}},
        "syl": {"ov": {}, "add": []}
      }
      """.trimIndent()

    val parsed = HubJsonCodec.parseStateJson(rawJson)
    assertEquals(1L, parsed.schemaVersion)
    assertEquals(listOf("qa.arithmetic.percentage"), parsed.bookmarks)
    assertTrue(parsed.topicsEntries.containsKey("qa.arithmetic.percentage"))
    assertEquals(1, parsed.arrayBuckets["tasks"]?.size)
    assertEquals(1, parsed.arrayBuckets["mocks"]?.size)
    assertEquals(1, parsed.arrayBuckets["notes"]?.size)

    val accountData =
      mapOf<String, Any?>(
        "schemaVersion" to parsed.schemaVersion,
        "profile" to parsed.profile,
        "ui" to parsed.ui,
        "bookmarks" to parsed.bookmarks,
        "ach" to parsed.ach,
        "genDays" to parsed.genDays,
        "examEdits" to parsed.examEdits,
        "syl" to parsed.syl,
        "qstat" to parsed.qstat,
      )
    val buckets = LinkedHashMap<String, Map<String, Any?>>()
    buckets["topics"] = mapOf("entries" to parsed.topicsEntries)
    for ((k, v) in parsed.arrayBuckets) {
      buckets[k] = mapOf("items" to v)
    }

    val reassembled = HubJsonCodec.assembleStateJson(accountData, buckets, "Fallback")
    val obj = JSONObject(reassembled)
    assertEquals("Aarav", obj.getJSONObject("profile").getString("name"))
    assertEquals(true, obj.getJSONObject("profile").getBoolean("onboarded"))

    val pctTopic = obj.getJSONObject("topics").getJSONObject("qa.arithmetic.percentage")
    assertEquals(2, pctTopic.getInt("status"))
    assertTrue(pctTopic.isNull("diff"))
    assertTrue(pctTopic.isNull("imp"))

    val byExam = pctTopic.getJSONObject("byExam")
    assertEquals("Hard", byExam.getJSONObject("cgl").getString("diff"))
    assertEquals("Low", byExam.getJSONObject("cgl").getString("imp"))
    assertEquals("Easy", byExam.getJSONObject("chsl").getString("diff"))
    assertEquals("High", byExam.getJSONObject("chsl").getString("imp"))
    assertEquals("Medium", byExam.getJSONObject("all").getString("diff"))
    assertEquals("Medium", byExam.getJSONObject("all").getString("imp"))

    assertEquals(154.5, obj.getJSONArray("mocks").getJSONObject(0).getDouble("score"), 0.001)
    assertEquals("Trigonometry Sheet", obj.getJSONArray("notes").getJSONObject(0).getString("title"))
  }

  @Test
  fun `assembleStateJson falls back cleanly for brand new empty account`() {
    val json = HubJsonCodec.assembleStateJson(null, emptyMap(), "Priya Sharma")
    val obj = JSONObject(json)
    assertEquals(1, obj.getInt("v"))
    assertEquals("Priya Sharma", obj.getJSONObject("profile").getString("name"))
    assertEquals(0, obj.getJSONArray("tasks").length())
    assertEquals(0, obj.getJSONObject("topics").length())
  }

  @Test
  fun `parseStateJson clamps schema version and handles missing optional buckets`() {
    val parsed = HubJsonCodec.parseStateJson("""{"v": 99, "bookmarks": ["b0", "", "b1"]}""")
    assertEquals(10L, parsed.schemaVersion)
    assertEquals(listOf("b0", "b1"), parsed.bookmarks)
    assertTrue(parsed.topicsEntries.isEmpty())
    for (bucket in HubJsonCodec.ARRAY_BUCKETS) {
      assertEquals(0, parsed.arrayBuckets[bucket]?.size)
    }
  }
}
