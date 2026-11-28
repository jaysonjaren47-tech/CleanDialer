package com.jason.cleandialer

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** A text that will be sent later. */
data class ScheduledSms(val id: Long, val address: String, val body: String, val time: Long, val subId: Int)

/**
 * Small settings store for Messages: pinned, muted and blocked chats, Promotions overrides,
 * the SIM used per chat and scheduled messages. Values are Compose state so screens update instantly.
 * Chats are identified by [addrKey] (last 9 digits of the number, or the sender name for names like "MTN").
 */
object MessagePrefs {

    private var prefs: SharedPreferences? = null

    var pinned by mutableStateOf<Set<String>>(emptySet())
        private set
    var muted by mutableStateOf<Set<String>>(emptySet())
        private set
    var blocked by mutableStateOf<Set<String>>(emptySet())
        private set
    var forcePromo by mutableStateOf<Set<String>>(emptySet())
        private set
    var forceMain by mutableStateOf<Set<String>>(emptySet())
        private set
    var scheduled by mutableStateOf<List<ScheduledSms>>(emptyList())
        private set

    /** Safe to call many times; only the first call loads from disk. */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("messages_prefs", Context.MODE_PRIVATE)
        prefs = p
        pinned = p.getStringSet("pinned", null).orEmpty().toSet()
        muted = p.getStringSet("muted", null).orEmpty().toSet()
        blocked = p.getStringSet("blocked", null).orEmpty().toSet()
        forcePromo = p.getStringSet("force_promo", null).orEmpty().toSet()
        forceMain = p.getStringSet("force_main", null).orEmpty().toSet()
        scheduled = parseScheduled(p.getString("scheduled", null))
    }

    private fun save(name: String, value: Set<String>) {
        prefs?.edit()?.putStringSet(name, HashSet(value))?.apply()
    }

    fun setPinned(key: String, on: Boolean) {
        pinned = if (on) pinned + key else pinned - key
        save("pinned", pinned)
    }

    fun setMuted(key: String, on: Boolean) {
        muted = if (on) muted + key else muted - key
        save("muted", muted)
    }

    fun setBlocked(key: String, on: Boolean) {
        blocked = if (on) blocked + key else blocked - key
        save("blocked", blocked)
    }

    /** Moves a chat to the Promotions list (true) or back to the main list (false). */
    fun setPromo(key: String, promo: Boolean) {
        forcePromo = if (promo) forcePromo + key else forcePromo - key
        forceMain = if (promo) forceMain - key else forceMain + key
        save("force_promo", forcePromo)
        save("force_main", forceMain)
    }

    // ---- SIM used for a chat -------------------------------------------------------------------

    fun simFor(key: String): Int = prefs?.getInt("sim_$key", -1) ?: -1

    fun setSim(key: String, subId: Int) {
        prefs?.edit()?.putInt("sim_$key", subId)?.apply()
    }

    // ---- Scheduled messages --------------------------------------------------------------------

    fun addScheduled(item: ScheduledSms) {
        scheduled = scheduled + item
        saveScheduled()
    }

    fun removeScheduled(id: Long): ScheduledSms? {
        val found = scheduled.firstOrNull { it.id == id }
        scheduled = scheduled.filter { it.id != id }
        saveScheduled()
        return found
    }

    private fun saveScheduled() {
        val arr = JSONArray()
        for (s in scheduled) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("address", s.address)
                    .put("body", s.body)
                    .put("time", s.time)
                    .put("subId", s.subId)
            )
        }
        prefs?.edit()?.putString("scheduled", arr.toString())?.apply()
    }

    private fun parseScheduled(raw: String?): List<ScheduledSms> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ScheduledSms(o.getLong("id"), o.getString("address"), o.getString("body"), o.getLong("time"), o.optInt("subId", -1))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
