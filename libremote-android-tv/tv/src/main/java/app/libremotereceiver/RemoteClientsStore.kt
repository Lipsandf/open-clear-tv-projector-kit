package app.libremotereceiver

import android.annotation.SuppressLint
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores phones paired to the fallback TV Remote Server (port 6466/6467) on AOSP devices
 * that lack Google's Android TV Remote Service.
 */
@SuppressLint("ApplySharedPref")
class RemoteClientsStore(context: Context) {
    data class RemotePhone(val pin: String, val name: String, val pairedMs: Long)

    private val prefs = context.getSharedPreferences("remote_clients", Context.MODE_PRIVATE)
    private val listeners = mutableListOf<() -> Unit>()

    @Synchronized
    fun all(): List<RemotePhone> {
        val raw = prefs.getString(KEY_CLIENTS, "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val pin = obj.optString("pin")
            if (pin.isBlank()) null else RemotePhone(pin, obj.optString("name"), obj.optLong("pairedMs"))
        }
    }

    @Synchronized
    fun isPaired(pin: String): Boolean = all().any { it.pin == pin }

    @Synchronized
    fun addOrUpdate(pin: String, name: String) {
        val current = all().filterNot { it.pin == pin }
        val updated = current + RemotePhone(pin, name, System.currentTimeMillis())
        save(updated)
    }

    @Synchronized
    fun remove(pin: String) {
        save(all().filterNot { it.pin == pin })
    }

    fun addListener(listener: () -> Unit) {
        synchronized(listeners) { listeners += listener }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners -= listener }
    }

    private fun save(list: List<RemotePhone>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("pin", it.pin).put("name", it.name).put("pairedMs", it.pairedMs))
        }
        prefs.edit().putString(KEY_CLIENTS, arr.toString()).commit()
        synchronized(listeners) { listeners.toList() }.forEach { it() }
    }

    private companion object {
        const val KEY_CLIENTS = "clients"
    }
}
