package com.grudtbonefont.sleeplectures

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AppPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) = sp.edit().putFloat("speed", v).apply()

    var queueIndex: Int
        get() = sp.getInt("queue_index", 0)
        set(v) = sp.edit().putInt("queue_index", v).apply()

    var queuePosition: Long
        get() = sp.getLong("queue_pos", 0)
        set(v) = sp.edit().putLong("queue_pos", v).apply()

    var noiseType: String
        get() = sp.getString("noise_type", NOISE_RAIN) ?: NOISE_RAIN
        set(v) = sp.edit().putString("noise_type", v).apply()

    var noiseVolume: Float
        get() = sp.getFloat("noise_volume", 0.4f)
        set(v) = sp.edit().putFloat("noise_volume", v).apply()

    var batteryAsked: Boolean
        get() = sp.getBoolean("battery_asked", false)
        set(v) = sp.edit().putBoolean("battery_asked", v).apply()

    fun nextUid(): Long {
        val n = sp.getLong("uid", 1) + 1
        sp.edit().putLong("uid", n).apply()
        return n
    }

    var queue: List<QueueEntry>
        get() {
            val s = sp.getString("queue", null) ?: return emptyList()
            return try {
                val a = JSONArray(s)
                (0 until a.length()).map {
                    val o = a.getJSONObject(it)
                    QueueEntry(o.getLong("uid"), o.getString("key"))
                }
            } catch (e: Exception) { emptyList() }
        }
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("uid", it.uid).put("key", it.key)) }
            sp.edit().putString("queue", a.toString()).apply()
        }

    companion object {
        const val NOISE_WHITE = "white"
        const val NOISE_BROWN = "brown"
        const val NOISE_RAIN = "rain"
        val NOISE_TYPES = listOf(NOISE_WHITE, NOISE_RAIN, NOISE_BROWN)
        fun noiseName(t: String) = when (t) {
            NOISE_WHITE -> "Белый шум"
            NOISE_BROWN -> "Коричневый шум"
            else -> "Дождь"
        }
    }
}
