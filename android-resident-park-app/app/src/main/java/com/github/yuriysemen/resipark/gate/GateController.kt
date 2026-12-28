package com.github.yuriysemen.resipark.gate

/** Gate state as the controller reads it from the end switches and the motor. */
enum class GateStatus { CLOSED, OPENING, OPEN, CLOSING, STOPPED }

enum class AlertType {
    HELD_OPEN,
    MANUAL_ALARM,
    /** No word from the gate controller (Bluetooth) for a while. */
    GATE_OFFLINE,
    /** "App closes the gate" mode: the gate didn't reach the closed end after the close pulse. */
    CLOSE_FAILED,
    /** An Open (button or plate) couldn't be sent: the gate controller wasn't connected. */
    NOT_OPENED,
}

data class GateAlert(val type: AlertType, val message: String, val wallMs: Long)

enum class EventKind { COMMAND, ACCESS_GRANTED, ACCESS_DENIED, ALERT, INFO }

data class GateEvent(val wallMs: Long, val kind: EventKind, val text: String)

/** What happened to a recognised plate. */
enum class PlateDecision {
    AUTO_ACCEPTED,
    REJECTED,
    ACCEPTED_MANUALLY,
    /**
     * Not allowed, but the gate was already open (for the car in front) and it drove in behind.
     * The app can't stop that (it never closes the gate), so it only records it.
     */
    FOLLOWED_IN,
    /**
     * Not allowed by the app, but someone opened the gate with its own controls (a remote or the
     * control panel) and the car came in. That's a person's decision, so it's only recorded.
     */
    LET_IN_BY_REMOTE,
}

/** One row of the "recent plates" box: a plate number and what was done with it. */
data class RecentPlate(
    val plate: String,
    val wallMs: Long,
    val decision: PlateDecision,
    /** Short why: who it is, "not on the list", "expired 10.12.2026". */
    val detail: String,
)

data class GateSnapshot(
    val status: GateStatus,
    val position: Float,
    val sirenOn: Boolean,
    val alerts: List<GateAlert>,
    /** Newest first. */
    val events: List<GateEvent>,
    /** Last plate that was refused, so the UI can offer "open anyway" / "add to the access list". */
    val lastDeniedPlate: String?,
    /** Latest recognised plates, newest first, at most [GateController.Config.recentPlates]. */
    val recentPlates: List<RecentPlate>,
)

/**
 * Gate control logic: open commands, access by plate, and alerts. The app only ever opens the
 * gate. The gate closes by itself, and people can also open it with its own controls (a remote or
 * the control panel); the controller watches both through the end switches and records them. Pure Kotlin with
 * an explicit clock ([tick] / `nowMs` arguments), so it's unit-testable and doesn't care whether
 * the [device] is the real gate controller or a test double.
 */
class GateController(
    private val device: GateDevice,
    private val config: Config = Config(),
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    data class Config(
        /** Alert when the gate has been not-closed for this long (its own auto-close failed). */
        val heldOpenAlertMs: Long = 60_000L,
        /**
         * The same plate is listed (recent plates, log) at most once in this window, so a car
         * standing at the gate isn't logged again on every frame. Also how long a car that was
         * let in "covers" its one-character misreads.
         */
        val plateCooldownMs: Long = 120_000L,
        /** An allowed car seen again while the gate is closed or closing re-opens it, at most this often. */
        val reopenMinMs: Long = 5_000L,
        /** "Every car allowed": frames with an unread plate needed before the gate opens for it. */
        val unreadConfirmFrames: Int = 2,
        /**
         * A plate is rejected only after the same reading came this many times, each within
         * [confirmWindowMs] of the previous one: one OCR misread must not produce a rejection.
         */
        val rejectConfirmReads: Int = 2,
        val confirmWindowMs: Long = 5_000L,
        /** How many plates the "recent plates" box keeps. */
        val recentPlates: Int = 3,
        val maxEvents: Int = 50,
        /** The gate controller must be unreachable this long before the "offline" alert. */
        val offlineAlertMs: Long = 10_000L,
    )

    /** Plates allowed to open the gate, permanent or until a date. */
    var accessList: List<AccessEntry> = emptyList()

    /**
     * "Every car allowed" (e.g. a camera at the exit): every plate opens the gate as if it were on
     * the access list, and so does a plate that can't be read ([onUnreadPlate]).
     */
    var everyCarAllowed: Boolean = false

    /**
     * The "Siren (alarm)" setting (REQ-049). Off: the siren is never sounded (the gate may have
     * none wired); alerts are still raised and shown. Change it with [setAlarmEnabled].
     */
    var alarmEnabled: Boolean = true
        private set

    /**
     * Turns the alarm feature on or off. Turning it off while the siren sounds stops the siren at
     * once and clears the alarm alert. [log] false for the value restored at start.
     */
    fun setAlarmEnabled(on: Boolean, log: Boolean = true) {
        if (alarmEnabled == on) return
        alarmEnabled = on
        if (!on && sirenOn) {
            sirenOn = false
            device.setSiren(false)
            alerts.remove(AlertType.MANUAL_ALARM)
            if (log) log(EventKind.INFO, "Alarm turned off — siren stopped")
        } else if (log) {
            log(EventKind.INFO, if (on) "Alarm on" else "Alarm off")
        }
    }

    /** The app has sent OPEN and the gate hasn't reached the open end yet. */
    private var appOpening = false
    /** Who opened the gate this time; null while it's closed. */
    private var openedBy: Opener? = null
    private var lastMotion = device.motion
    private var notClosedSinceMs: Long? = null
    private var deniedAtMs = 0L
    private var lastNowMs = 0L
    private var sirenOn = false
    private var offlineSinceMs: Long? = null
    private var offlineReported = false
    private var closeFailedReported = false
    private var lastDeniedPlate: String? = null
    private val recent = ArrayDeque<RecentPlate>()
    private val alerts = LinkedHashMap<AlertType, GateAlert>()
    private val events = ArrayDeque<GateEvent>()
    private val plateSeenAtMs = HashMap<String, Long>()
    /** Plate key → (display, when) of cars let in, automatically or by hand. */
    private val letInAtMs = HashMap<String, Pair<String, Long>>()
    /** Plate key → when the gate was last opened for it. */
    private val openedForAtMs = HashMap<String, Long>()
    /** Plate key → (equal readings so far, last reading time) for not-yet-confirmed rejections. */
    private val pendingRejects = HashMap<String, Pair<Int, Long>>()

    fun status(): GateStatus = when {
        device.motion == GateMotion.OPENING -> GateStatus.OPENING
        device.motion == GateMotion.CLOSING -> GateStatus.CLOSING
        device.closedSwitch -> GateStatus.CLOSED
        device.openSwitch -> GateStatus.OPEN
        else -> GateStatus.STOPPED
    }

    // ---- Commands ----

    fun open(nowMs: Long, reason: String) {
        log(EventKind.COMMAND, "Open: $reason")
        lastDeniedPlate = null
        lastOpenAtMs = nowMs
        if (!device.online) {
            // Never silently: the car (or the person at the panel) is waiting.
            raise(AlertType.NOT_OPENED, "Not opened ($reason): gate controller not connected")
            return
        }
        // Sent even when already open: the operator then restarts its own auto-close timer.
        device.send(GateCommand.OPEN)
        if (!device.openSwitch) appOpening = true
        openedBy = Opener.APP
    }

    /**
     * Closes the gate now instead of waiting for the controller's close delay (a Gate Monitor's
     * "Close now", REQ-048 §6a). The gate operator's photocells still stop it on an obstacle.
     * Returns what to tell the person who asked.
     */
    fun close(reason: String): String {
        log(EventKind.COMMAND, "Close: $reason")
        if (!device.online) {
            log(EventKind.INFO, "Not closed ($reason): gate controller not connected")
            return "Not closed: gate controller not connected"
        }
        if (device.closedSwitch && device.motion == GateMotion.IDLE) return "The gate is already closed"
        device.send(GateCommand.CLOSE)
        appOpening = false
        return "Close sent"
    }

    /**
     * Siren off from a Gate Monitor (REQ-048 §6a): also clears the alarm alert that started it, so
     * it doesn't sound again straight away. Returns what to tell the person who asked.
     */
    fun sirenOff(reason: String): String {
        if (!sirenOn) return "The siren is already off"
        sirenOn = false
        device.setSiren(false)
        alerts.remove(AlertType.MANUAL_ALARM)
        log(EventKind.INFO, "Siren turned off $reason")
        return "Siren off"
    }

    fun setSiren(on: Boolean, reason: String) {
        if (sirenOn == on) return
        if (on && !alarmEnabled) {
            log(EventKind.INFO, "Siren not sounded ($reason): alarm is off")
            return
        }
        sirenOn = on
        device.setSiren(on)
        if (on) raise(AlertType.MANUAL_ALARM, "Alarm: $reason") else log(EventKind.INFO, "Siren off")
    }

    /** Clears all alerts and silences the siren. */
    fun acknowledgeAlerts() {
        if (alerts.isEmpty() && !sirenOn) return
        alerts.clear()
        if (sirenOn) device.setSiren(false)
        sirenOn = false
        log(EventKind.INFO, "Alerts acknowledged")
    }


    // ---- Plates ----

    /**
     * A plate number read by the camera (one frame).
     *
     * - On the access list and active: opens the gate. Seen again within
     *   [Config.plateCooldownMs] it isn't listed again, but it re-opens a closed or closing gate.
     * - Otherwise it's rejected (or, if the gate is already open for someone else, recorded as
     *   having come in behind them), but only after [Config.rejectConfirmReads] equal readings, and
     *   not when it's one character away from a car let in within [Config.plateCooldownMs]:
     *   that's almost always a misread of the same car (C read as O, 8 as B). A near match never
     *   opens the gate; it only suppresses the false "not allowed".
     */
    fun onPlateRecognized(plate: String, nowMs: Long) {
        val key = normalizePlate(plate)
        if (key.isEmpty()) return
        val handledAt = plateSeenAtMs[key]
        val recentlyHandled = handledAt != null && nowMs - handledAt < config.plateCooldownMs

        val wallNow = wallClock()
        val matches = accessList.filter { it.key == key }
        val active = matches.firstOrNull { it.isActive(wallNow) }
        val allowedNote: String? = when {
            active != null -> active.note
            everyCarAllowed -> EVERY_CAR_NOTE
            else -> null
        }
        if (allowedNote != null) {
            pendingRejects.remove(key)
            if (recentlyHandled) {
                val status = status()
                val lastOpen = openedForAtMs[key] ?: Long.MIN_VALUE / 2
                if ((status == GateStatus.CLOSED || status == GateStatus.CLOSING) &&
                    nowMs - lastOpen >= config.reopenMinMs
                ) {
                    log(EventKind.ACCESS_GRANTED, "Allowed $plate again")
                    letIn(key, plate, nowMs)
                }
                return
            }
            plateSeenAtMs[key] = nowMs
            val who = allowedNote.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            val until = active?.validUntilMs?.let { ", until ${AccessDates.format(it)}" }.orEmpty()
            log(EventKind.ACCESS_GRANTED, "Allowed $plate$who$until")
            dropRejectedLookalikes(key)
            addRecent(plate, PlateDecision.AUTO_ACCEPTED, allowedNote.ifBlank { "on the list" })
            letIn(key, plate, nowMs)
            return
        }

        if (recentlyHandled) return

        // A one-character variant of a car that was just let in: a misread, not a new car.
        val twin = letInAtMs.entries.firstOrNull { (k, v) ->
            nowMs - v.second < config.plateCooldownMs && withinOneEdit(k, key)
        }
        if (twin != null) {
            plateSeenAtMs[key] = nowMs
            pendingRejects.remove(key)
            log(EventKind.INFO, "Ignored $plate: probably a misread of ${twin.value.first}")
            return
        }

        // Confirm before rejecting.
        val pending = pendingRejects[key]
        val count = if (pending != null && nowMs - pending.second <= config.confirmWindowMs) pending.first + 1 else 1
        if (count < config.rejectConfirmReads) {
            pendingRejects[key] = count to nowMs
            return
        }
        pendingRejects.remove(key)
        plateSeenAtMs[key] = nowMs

        val expired = matches.mapNotNull { it.validUntilMs }.maxOrNull()
        val why = if (expired != null) "expired ${AccessDates.format(expired)}" else "not on the list"
        if (status() != GateStatus.CLOSED && openedBy == Opener.REMOTE) {
            log(EventKind.ACCESS_DENIED, "$plate came in, gate opened by remote or control panel ($why)")
            addRecent(plate, PlateDecision.LET_IN_BY_REMOTE, why)
            letInAtMs[key] = plate to nowMs
            return
        }
        if (status() != GateStatus.CLOSED) {
            // The gate is open for someone else: this car comes in behind. Nothing to refuse,
            // so no "not allowed" banner; just keep a record of it.
            log(EventKind.ACCESS_DENIED, "$plate came in through the open gate ($why)")
            addRecent(plate, PlateDecision.FOLLOWED_IN, why)
            return
        }
        if (expired != null) {
            log(EventKind.ACCESS_DENIED, "$plate: access expired ${AccessDates.format(expired)}, not opened")
            addRecent(plate, PlateDecision.REJECTED, "expired ${AccessDates.format(expired)}")
        } else {
            log(EventKind.ACCESS_DENIED, "Unknown plate $plate: not opened")
            addRecent(plate, PlateDecision.REJECTED, "not on the list")
        }
        lastDeniedPlate = plate
        deniedAtMs = nowMs
    }

    /**
     * The operator lets the last refused car in after all: opens the gate and marks that plate as
     * accepted by hand in the recent plates.
     */
    fun acceptDenied(nowMs: Long) {
        val plate = lastDeniedPlate ?: return
        val key = normalizePlate(plate)
        val i = recent.indexOfFirst { normalizePlate(it.plate) == key && it.decision == PlateDecision.REJECTED }
        if (i >= 0) recent[i] = recent[i].copy(decision = PlateDecision.ACCEPTED_MANUALLY, detail = "")
        letInAtMs[key] = plate to nowMs
        openedForAtMs[key] = nowMs
        open(nowMs, "manual, for $plate")
    }

    /**
     * A plate was detected but its number couldn't be read. Only acts in [everyCarAllowed] mode:
     * after [Config.unreadConfirmFrames] such frames within [Config.confirmWindowMs] of each other
     * (one stray box must not open the gate), a closed or closing gate is opened, at most every
     * [Config.reopenMinMs], and not right after any other opening.
     */
    fun onUnreadPlate(nowMs: Long) {
        if (!everyCarAllowed) return
        unreadFrames = if (nowMs - lastUnreadAtMs <= config.confirmWindowMs) unreadFrames + 1 else 1
        lastUnreadAtMs = nowMs
        if (unreadFrames < config.unreadConfirmFrames) return
        val status = status()
        if (status != GateStatus.CLOSED && status != GateStatus.CLOSING) return
        if (nowMs - lastOpenAtMs < config.reopenMinMs) return
        log(EventKind.ACCESS_GRANTED, "Allowed a car with an unread plate ($EVERY_CAR_NOTE)")
        open(nowMs, "car, plate not read")
    }

    private var unreadFrames = 0
    private var lastUnreadAtMs = Long.MIN_VALUE / 2
    private var lastOpenAtMs = Long.MIN_VALUE / 2

    private fun letIn(key: String, plate: String, nowMs: Long) {
        letInAtMs[key] = plate to nowMs
        openedForAtMs[key] = nowMs
        open(nowMs, "allowed plate $plate")
    }

    /** A car was just let in: rejected rows that were misreads of it come off the card. */
    private fun dropRejectedLookalikes(key: String) {
        recent.removeAll { it.decision == PlateDecision.REJECTED && withinOneEdit(normalizePlate(it.plate), key) }
    }

    /**
     * The gate started opening without the app: someone used a remote or the control panel. If a
     * car was refused just before, that's the car they let in: its row says so and the banner goes.
     */
    private fun openedWithRemote(nowMs: Long) {
        openedBy = Opener.REMOTE
        log(EventKind.INFO, "Gate opened by remote or control panel")
        val plate = lastDeniedPlate ?: return
        if (nowMs - deniedAtMs > config.plateCooldownMs) return
        val key = normalizePlate(plate)
        val i = recent.indexOfFirst { normalizePlate(it.plate) == key && it.decision == PlateDecision.REJECTED }
        if (i >= 0) recent[i] = recent[i].copy(decision = PlateDecision.LET_IN_BY_REMOTE)
        letInAtMs[key] = plate to nowMs
        lastDeniedPlate = null
    }

    private enum class Opener { APP, REMOTE }

    private fun addRecent(plate: String, decision: PlateDecision, detail: String) {
        recent.addFirst(RecentPlate(plate, wallClock(), decision, detail))
        while (recent.size > config.recentPlates) recent.removeLast()
    }

    // ---- Time ----

    fun tick(nowMs: Long) {
        lastNowMs = nowMs
        device.tick(nowMs)

        if (!device.online) {
            // The switches are unknown while the controller is unreachable: judge nothing from them.
            val since = offlineSinceMs ?: nowMs.also { offlineSinceMs = it }
            if (!offlineReported && nowMs - since >= config.offlineAlertMs) {
                offlineReported = true
                raise(AlertType.GATE_OFFLINE, "Gate controller offline")
            }
            notClosedSinceMs = null
            return
        }
        offlineSinceMs = null
        device.takeRefusals().forEach { log(EventKind.INFO, "Gate controller refused: $it") }
        if (offlineReported) {
            offlineReported = false
            alerts.remove(AlertType.GATE_OFFLINE)
            log(EventKind.INFO, "Gate controller online")
        }
        if (device.closeFailed) {
            // Once per failure, so acknowledging it doesn't bring it straight back.
            if (!closeFailedReported) {
                closeFailedReported = true
                raise(AlertType.CLOSE_FAILED, "Gate did not close")
            }
        } else if (closeFailedReported) {
            closeFailedReported = false
            alerts.remove(AlertType.CLOSE_FAILED)
        }

        // What the gate did by itself (or because we told it to), from its motion and switches.
        val motion = device.motion
        if (motion != lastMotion) {
            when {
                motion == GateMotion.OPENING && !appOpening -> openedWithRemote(nowMs)
                motion == GateMotion.CLOSING -> log(EventKind.INFO, "Gate closing")
                motion == GateMotion.IDLE && device.openSwitch -> log(EventKind.INFO, "Gate open")
                motion == GateMotion.IDLE && device.closedSwitch -> log(EventKind.INFO, "Gate closed")
            }
            lastMotion = motion
        }
        if (device.openSwitch || motion == GateMotion.CLOSING) appOpening = false
        if (device.closedSwitch && motion == GateMotion.IDLE) openedBy = null

        // Open for too long.
        if (device.closedSwitch) {
            notClosedSinceMs = null
        } else {
            val since = notClosedSinceMs ?: nowMs.also { notClosedSinceMs = it }
            if (nowMs - since >= config.heldOpenAlertMs && AlertType.HELD_OPEN !in alerts) {
                raise(AlertType.HELD_OPEN, "Gate has been open for over ${config.heldOpenAlertMs / 1000} s")
            }
        }
    }

    fun snapshot(): GateSnapshot = GateSnapshot(
        status = status(),
        position = device.position,
        sirenOn = sirenOn,
        alerts = alerts.values.toList(),
        events = events.toList(),
        lastDeniedPlate = lastDeniedPlate,
        recentPlates = recent.toList(),
    )

    // ---- Internals ----

    private fun raise(type: AlertType, message: String) {
        alerts[type] = GateAlert(type, message, wallClock())
        log(EventKind.ALERT, message)
    }

    fun logInfo(text: String) = log(EventKind.INFO, text)

    private fun log(kind: EventKind, text: String) {
        events.addFirst(GateEvent(wallClock(), kind, text))
        while (events.size > config.maxEvents) events.removeLast()
    }

    companion object {
        const val EVERY_CAR_NOTE = "every car allowed"

        /** Same plate except for one changed, added or removed character (a typical OCR slip). */
        fun withinOneEdit(a: String, b: String): Boolean {
            if (a == b) return true
            if (kotlin.math.abs(a.length - b.length) > 1) return false
            if (a.length == b.length) return a.indices.count { a[it] != b[it] } <= 1
            val (short, long) = if (a.length < b.length) a to b else b to a
            var i = 0
            while (i < short.length && short[i] == long[i]) i++
            return short.substring(i) == long.substring(i + 1)
        }

        private val CYRILLIC_LOOKALIKES = mapOf(
            'А' to 'A', 'В' to 'B', 'Е' to 'E', 'І' to 'I', 'К' to 'K', 'М' to 'M',
            'Н' to 'H', 'О' to 'O', 'Р' to 'P', 'С' to 'C', 'Т' to 'T', 'Х' to 'X',
        )

        /**
         * Plate key for comparison: upper case, letters and digits only, Cyrillic look-alikes mapped
         * to Latin (UA plates use letters that exist in both alphabets), so `аа 1234 вс` = `AA1234BC`.
         */
        fun normalizePlate(plate: String): String =
            plate.uppercase()
                .map { CYRILLIC_LOOKALIKES[it] ?: it }
                .filter { it in 'A'..'Z' || it in '0'..'9' }
                .joinToString("")
    }
}
