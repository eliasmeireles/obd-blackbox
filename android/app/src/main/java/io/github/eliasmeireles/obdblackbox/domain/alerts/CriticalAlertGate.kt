package io.github.eliasmeireles.obdblackbox.domain.alerts

/**
 * Picks which critical alerts sound now: once per occurrence and at most once every [minIntervalMs] for each kind.
 * It outlives the monitoring sessions, so changing the language or the vehicle does not sound the same alert again.
 */
class CriticalAlertGate(private val sameOccurrenceMs: Long = 10_000L, private val minIntervalMs: Long = 60_000L) {
    private data class Key(val id: AlertId, val simulated: Boolean)

    private data class Occurrence(val seenAt: Long, val soundedAt: Long?, val sounded: Boolean)

    private val occurrences = mutableMapOf<Key, Occurrence>()

    /** [at] comes from a monotonic clock. */
    @Synchronized
    fun due(alerts: List<Alert>, simulated: Boolean, at: Long): List<Alert> =
        alerts.filter { it.severity == Severity.CRITICAL && isDue(Key(it.id, simulated), at) }

    private fun isDue(key: Key, at: Long): Boolean {
        val last = occurrences[key]
        val alreadySounded = last != null && last.sounded && at - last.seenAt <= sameOccurrenceMs
        val due = !alreadySounded && (last?.soundedAt == null || at - last.soundedAt >= minIntervalMs)
        occurrences[key] = Occurrence(at, if (due) at else last?.soundedAt, alreadySounded || due)
        return due
    }
}
