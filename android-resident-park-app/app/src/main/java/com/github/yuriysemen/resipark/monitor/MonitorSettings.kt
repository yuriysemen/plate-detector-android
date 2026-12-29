package com.github.yuriysemen.resipark.monitor

import android.content.Context
import androidx.core.content.edit
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import org.json.JSONArray
import org.json.JSONObject

/** A monitor phone paired with this gate (REQ-048 §2d). */
data class PairedMonitor(
    val idHex: String,
    val name: String,
    val secretHex: String,
    /** "May control the gate": open, close, siren off (§6a; siren off only while the alarm is on, REQ-049). */
    val mayControl: Boolean,
    /** "Listen": may hear the gate microphone. On by default; per monitor. */
    val mayListen: Boolean = true,
    /** "Talk back": may speak through the gate phone's speaker. On by default; per monitor. */
    val mayTalk: Boolean = true,
)

data class MonitorConfig(
    /** Monitoring on. Off by default; can only be on with a non-empty [allowList]. */
    val enabled: Boolean,
    /** Canonical [IpAllowList] entries. */
    val allowList: List<String>,
    val monitors: List<PairedMonitor>,
    /** This gate's id (hex), sent in the QR code and the NSD TXT record. */
    val gateIdHex: String,
    val gateName: String,
    /** Talk-back loudness, 0..1 of the phone's media volume range (default: maximum). */
    val talkVolume: Float,
) {
    val active: Boolean get() = enabled && allowList.isNotEmpty()
}

/** SharedPreferences storage for the monitoring settings. Main thread. */
class MonitorSettings(context: Context) {
    private val prefs = context.getSharedPreferences("monitor_prefs", Context.MODE_PRIVATE)

    fun load(): MonitorConfig {
        val gateId = prefs.getString(KEY_GATE_ID, null) ?: MonitorProtocol.toHex(
            MonitorProtocol.randomBytes(MonitorProtocol.ID_LEN)
        ).also { prefs.edit { putString(KEY_GATE_ID, it) } }
        val allow = runCatching {
            val a = JSONArray(prefs.getString(KEY_ALLOW, "[]"))
            (0 until a.length()).mapNotNull { IpAllowList.parseEntry(a.getString(it)) }
        }.getOrDefault(emptyList())
        val monitors = runCatching {
            val a = JSONArray(prefs.getString(KEY_MONITORS, "[]"))
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                PairedMonitor(
                    o.getString("id"), o.getString("name"), o.getString("secret"),
                    mayControl = o.optBoolean("control", true),
                    // "audio": the one switch an earlier test build had for both.
                    mayListen = o.optBoolean("listen", o.optBoolean("audio", true)),
                    mayTalk = o.optBoolean("talk", o.optBoolean("audio", true)),
                )
            }
        }.getOrDefault(emptyList())
        return MonitorConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false) && allow.isNotEmpty(),
            allowList = allow,
            monitors = monitors,
            gateIdHex = gateId,
            gateName = prefs.getString(KEY_GATE_NAME, null) ?: "Gate",
            talkVolume = prefs.getFloat(KEY_TALK_VOLUME, 1f),
        )
    }

    fun save(c: MonitorConfig) {
        prefs.edit {
            putBoolean(KEY_ENABLED, c.enabled && c.allowList.isNotEmpty())
            putString(KEY_ALLOW, JSONArray(c.allowList).toString())
            putString(KEY_MONITORS, JSONArray().apply {
                c.monitors.forEach {
                    put(JSONObject().put("id", it.idHex).put("name", it.name).put("secret", it.secretHex).put("control", it.mayControl).put("listen", it.mayListen).put("talk", it.mayTalk))
                }
            }.toString())
            putString(KEY_GATE_ID, c.gateIdHex)
            putString(KEY_GATE_NAME, c.gateName)
            putFloat(KEY_TALK_VOLUME, c.talkVolume)
        }
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_ALLOW = "allow_list"
        const val KEY_MONITORS = "monitors"
        const val KEY_GATE_ID = "gate_id"
        const val KEY_GATE_NAME = "gate_name"
        const val KEY_TALK_VOLUME = "talk_volume"
    }
}
