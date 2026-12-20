package io.extend.android.core.storage

import android.content.Context
import io.extend.android.core.protocol.ExtendEndpoint
import io.extend.android.core.protocol.LanAddressValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores recent local computer endpoints (IP, port, timestamp, last resolution).
 * Never persists one-time pairing codes or authentication secrets.
 */
class HistoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _entries = MutableStateFlow(loadEntriesLocked())
    val entries: StateFlow<List<ConnectionHistoryEntry>> = _entries.asStateFlow()

    fun recordConnection(
        endpoint: ExtendEndpoint,
        resolution: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (!LanAddressValidator.isPrivateIpv4(endpoint.host) || endpoint.port !in 1..65535) return
        synchronized(lock) {
            val current = _entries.value.toMutableList()
            val existing = current.firstOrNull { it.host == endpoint.host && it.port == endpoint.port }
            current.removeAll { it.host == endpoint.host && it.port == endpoint.port }
            val updated = ConnectionHistoryEntry(
                host = endpoint.host,
                port = endpoint.port,
                lastConnectedAtMs = nowMs,
                lastResolution = resolution ?: existing?.lastResolution,
            )
            current.add(0, updated)
            val trimmed = current.take(MAX_ENTRIES)
            saveEntriesLocked(trimmed)
            _entries.value = trimmed
        }
    }

    fun updateResolution(endpoint: ExtendEndpoint, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val resText = "$width × $height"
        synchronized(lock) {
            val current = _entries.value
            val idx = current.indexOfFirst { it.host == endpoint.host && it.port == endpoint.port }
            if (idx < 0 || current[idx].lastResolution == resText) return
            val updated = current.toMutableList()
            updated[idx] = updated[idx].copy(lastResolution = resText)
            saveEntriesLocked(updated)
            _entries.value = updated
        }
    }

    fun remove(endpoint: ExtendEndpoint) {
        synchronized(lock) {
            val updated = _entries.value.filterNot { it.host == endpoint.host && it.port == endpoint.port }
            saveEntriesLocked(updated)
            _entries.value = updated
        }
    }

    fun clearAll() {
        synchronized(lock) {
            prefs.edit().remove(KEY_HISTORY).apply()
            _entries.value = emptyList()
        }
    }

    private fun loadEntriesLocked(): List<ConnectionHistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<ConnectionHistoryEntry>(arr.length())
            for (i in 0 until minOf(arr.length(), MAX_ENTRIES)) {
                val obj = arr.optJSONObject(i) ?: continue
                val host = obj.optString("host", "")
                val port = obj.optInt("port", -1)
                val ts = obj.optLong("lastConnectedAtMs", 0L)
                val res = obj.optString("lastResolution", "").takeIf { it.isNotEmpty() }
                if (LanAddressValidator.isPrivateIpv4(host) && port in 1..65535 && ts > 0L) {
                    list.add(
                        ConnectionHistoryEntry(
                            host = host,
                            port = port,
                            lastConnectedAtMs = ts,
                            lastResolution = res,
                        ),
                    )
                }
            }
            list
        }.getOrElse { emptyList() }
    }

    private fun saveEntriesLocked(entries: List<ConnectionHistoryEntry>) {
        val arr = JSONArray()
        for (entry in entries) {
            val obj = JSONObject()
                .put("host", entry.host)
                .put("port", entry.port)
                .put("lastConnectedAtMs", entry.lastConnectedAtMs)
            if (entry.lastResolution != null) {
                obj.put("lastResolution", entry.lastResolution)
            }
            arr.put(obj)
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "extend_connection_history"
        private const val KEY_HISTORY = "entries_v1"
        private const val MAX_ENTRIES = 12
    }
}
