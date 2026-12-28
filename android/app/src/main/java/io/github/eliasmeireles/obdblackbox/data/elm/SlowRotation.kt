package io.github.eliasmeireles.obdblackbox.data.elm

/**
 * Shares the second request of each cycle among the PIDs that can wait, and keeps their last values.
 * A turn has only what [fitsOneFrame]: a longer reply takes the adapter more time and would delay the fast PIDs.
 */
internal class SlowRotation(private val fitsOneFrame: (List<Int>) -> Boolean) {
    private val values = mutableMapOf<Int, Pair<IntArray, Long>>()
    private val rareAskedMs = mutableMapOf<Int, Long>()
    private var cursor = 0
    private var lapStartedMs: Long? = null
    private var lapMs = 0L

    /** PIDs to ask now: one of the [RARE] when it is due, then the next ones of the rotation, up to [limit]. */
    fun next(slow: List<Int>, limit: Int, now: Long): List<Int> {
        if (lapStartedMs == null) lapStartedMs = now
        val (rare, regular) = slow.partition { it in RARE }
        val turn = rare.filter { pid -> rareAskedMs[pid]?.let { now - it >= RARE_EVERY_MS } ?: true }.take(1).toMutableList()
        turn.forEach { rareAskedMs[it] = now }
        val size = minOf(limit, turn.size + regular.size)
        while (turn.size < size) {
            val pid = regular[cursor % regular.size]
            if (turn.isNotEmpty() && !fitsOneFrame(turn + pid)) break
            turn += pid
            cursor = (cursor + 1) % regular.size
            if (cursor == 0) finishLap(now)
        }
        return turn
    }

    fun store(pid: Int, data: IntArray, now: Long) {
        values[pid] = data to now
    }

    /** The last value, while it is recent for how often the PID is asked; null after that. */
    fun value(pid: Int, now: Long): IntArray? {
        val lap = maxOf(lapMs, now - (lapStartedMs ?: now))
        val validMs = if (pid in RARE) 2 * RARE_EVERY_MS else maxOf(MIN_VALID_MS, 2 * lap)
        return values[pid]?.takeIf { now - it.second <= validMs }?.first
    }

    /** Forgets values and turns, so everything is asked again. */
    fun clear() {
        values.clear()
        rareAskedMs.clear()
        cursor = 0
        lapStartedMs = null
        lapMs = 0
    }

    private fun finishLap(now: Long) {
        lapMs = now - (lapStartedMs ?: now)
        lapStartedMs = now
    }

    companion object {
        /** Barometric pressure, ambient and oil temperature, fuel type, ethanol and odometer: they barely change. */
        val RARE = setOf(0x33, 0x46, 0x51, 0x52, 0x5C, 0xA6)
        const val RARE_EVERY_MS = 30_000L
        private const val MIN_VALID_MS = 5_000L
    }
}
