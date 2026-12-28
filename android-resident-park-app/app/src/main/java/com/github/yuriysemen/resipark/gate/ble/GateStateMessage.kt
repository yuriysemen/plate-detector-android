package com.github.yuriysemen.resipark.gate.ble

/** One `state` notification from the gate controller. */
data class GateStateMessage(
    /** "closed", "open", "between" or "fault". */
    val gate: String,
    val closedSwitch: Boolean,
    val openSwitch: Boolean,
    val siren: Boolean,
    /** Configured "App closes the gate" delay in seconds; 0 = the gate closes by itself. */
    val autoCloseS: Int,
    /** Seconds until the app-controlled close, or -1 when no countdown runs. */
    val autoCloseInS: Int,
    val closeFailed: Boolean,
    /**
     * Gate input mode: true = one step-by-step input on relay 3 (`"input":"single"`), false =
     * separate OPEN / CLOSE inputs; null from firmware older than 0.2.0, which has no such setting.
     */
    val singleInput: Boolean?,
    val seq: Long,
) {
    companion object {
        private val FIELD = Regex("\"(\\w+)\"\\s*:\\s*(\"[^\"]*\"|-?\\d+|\\[[^\\]]*\\])")

        /**
         * Reads the controller's flat JSON (DESIGN.md §7). No JSON library: org.json isn't
         * available in local unit tests, and the format is small and fixed. Null if required
         * fields are missing.
         */
        fun parse(json: String): GateStateMessage? {
            val f = fields(json)
            val gate = f["gate"]?.trim('"') ?: return null
            return GateStateMessage(
                gate = gate,
                closedSwitch = f["closed"] == "1",
                openSwitch = f["open"] == "1",
                siren = f["siren"] == "1",
                autoCloseS = f["autoclose"]?.toIntOrNull() ?: 0,
                autoCloseInS = f["autoclose_in"]?.toIntOrNull() ?: -1,
                closeFailed = f["close_failed"] == "1",
                singleInput = f["input"]?.trim('"')?.let { it == "single" },
                seq = f["seq"]?.toLongOrNull() ?: 0,
            )
        }

        /** Flat JSON → field name to raw value (strings keep their quotes). */
        fun fields(json: String): Map<String, String> =
            FIELD.findAll(json).associate { it.groupValues[1] to it.groupValues[2] }
    }
}
