package com.github.yuriysemen.resipark.monitor

/**
 * Whether this monitor listens to the gate audio (REQ-048 §4a, §5). Pure, unit-tested.
 *
 * - Starts **off** every time (a new connection starts from [ListenState()]).
 * - The Listen button turns it on for good ([manual]) or off.
 * - Hold-to-talk turns it on while the button is held and for [TALK_TAIL_MS] after release, so the
 *   answer is heard; then it turns off by itself. Pressing talk again within that time restarts the
 *   10 s from the next release.
 * - If listening was already on ([manual]), talking changes nothing and release turns nothing off.
 * - The Listen button during those 10 s makes listening permanent; [stop] ends it at once.
 */
data class ListenState(
    val manual: Boolean = false,
    val talkHeld: Boolean = false,
    /** End of the listening that a talk switched on; null when there is none. */
    val tempUntilMs: Long? = null,
) {
    fun listening(nowMs: Long): Boolean =
        manual || talkHeld || (tempUntilMs != null && nowMs < tempUntilMs)

    /** On only because of a talk (not by the Listen button). */
    fun temporary(nowMs: Long): Boolean = !manual && listening(nowMs)

    /** Seconds left of the after-talk listening, for "Listening · 7 s"; null when not counting. */
    fun secondsLeft(nowMs: Long): Int? {
        if (manual || talkHeld) return null
        val until = tempUntilMs ?: return null
        if (nowMs >= until) return null
        return ((until - nowMs + 999) / 1000).toInt()
    }

    fun onTalkPressed(): ListenState = copy(talkHeld = true)

    fun onTalkReleased(nowMs: Long): ListenState =
        if (manual) copy(talkHeld = false, tempUntilMs = null)
        else copy(talkHeld = false, tempUntilMs = nowMs + TALK_TAIL_MS)

    /** The Listen button: off → on, temporary → permanent, on → off. */
    fun onListenButton(nowMs: Long): ListenState = when {
        manual -> ListenState(talkHeld = talkHeld)
        temporary(nowMs) -> copy(manual = true, tempUntilMs = null)
        else -> copy(manual = true)
    }

    /** "Stop listening" (the notification action, or stopping the after-talk countdown). */
    fun stop(): ListenState = ListenState(talkHeld = talkHeld)

    /** Drops an expired after-talk window. */
    fun tick(nowMs: Long): ListenState =
        if (tempUntilMs != null && nowMs >= tempUntilMs) copy(tempUntilMs = null) else this

    companion object {
        const val TALK_TAIL_MS = 10_000L
    }
}
