package com.grudtbonefont.sleeplectures

import org.json.JSONArray
import org.json.JSONObject

data class Subject(val id: String, val name: String)

data class RemoteLecture(
    val id: String,
    val title: String,
    val subject: String,
    val subjectId: String,
    val durationMs: Long,
    val audio: String,
    val text: String,
    val timings: String,
    val sizeBytes: Long,
    val hash: String,
    val updated: String,
) {
    val key: String get() = "$subjectId/$id"
}

data class LectureIndex(val updated: String, val subjects: List<Subject>, val lectures: List<RemoteLecture>)

data class Word(val start: Long, val end: Long, val cs: Int, val ce: Int)
data class Segment(val kind: String, val start: Long, val end: Long, val cs: Int, val ce: Int)
data class Timings(val durationMs: Long, val words: List<Word>, val segments: List<Segment>)

data class LectureContent(val key: String, val text: String, val timings: Timings)

data class QueueEntry(val uid: Long, val key: String)

fun parseIndex(json: String): LectureIndex {
    val o = JSONObject(json)
    val subjects = mutableListOf<Subject>()
    val sa = o.optJSONArray("subjects") ?: JSONArray()
    for (i in 0 until sa.length()) {
        val s = sa.getJSONObject(i)
        subjects += Subject(s.getString("id"), s.getString("name"))
    }
    val lectures = mutableListOf<RemoteLecture>()
    val la = o.optJSONArray("lectures") ?: JSONArray()
    for (i in 0 until la.length()) {
        val l = la.getJSONObject(i)
        lectures += RemoteLecture(
            id = l.getString("id"),
            title = l.optString("title", l.getString("id")),
            subject = l.optString("subject", ""),
            subjectId = l.getString("subject_id"),
            durationMs = l.optLong("duration_ms", 0),
            audio = l.getString("audio"),
            text = l.getString("text"),
            timings = l.getString("timings"),
            sizeBytes = l.optLong("size_bytes", 0),
            hash = l.optString("hash", ""),
            updated = l.optString("updated", ""),
        )
    }
    for (l in lectures) {
        if (subjects.none { it.id == l.subjectId }) subjects += Subject(l.subjectId, l.subject)
    }
    return LectureIndex(o.optString("updated", ""), subjects, lectures)
}

fun parseTimings(json: String): Timings {
    val o = JSONObject(json)
    val words = mutableListOf<Word>()
    val wa = o.optJSONArray("words") ?: JSONArray()
    for (i in 0 until wa.length()) {
        val w = wa.getJSONObject(i)
        words += Word(w.getLong("start_ms"), w.getLong("end_ms"), w.getInt("char_start"), w.getInt("char_end"))
    }
    val segs = mutableListOf<Segment>()
    val sa = o.optJSONArray("segments") ?: JSONArray()
    for (i in 0 until sa.length()) {
        val s = sa.getJSONObject(i)
        segs += Segment(s.optString("kind", "sentence"), s.getLong("start_ms"), s.getLong("end_ms"),
            s.getInt("char_start"), s.getInt("char_end"))
    }
    return Timings(o.optLong("duration_ms", 0), words.sortedBy { it.start }, segs)
}

fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
}
