package io.github.eliasmeireles.obdblackbox.domain.alerts

/** Turns on when a limit is still exceeded [holdMs] after it was first passed, and off only when the value recovers. */
internal class SustainedCondition(private val holdMs: Long, private val maxGapMs: Long) {
    private var since: Long? = null
    private var lastAt = 0L
    private var active = false

    /** Between [exceeded] and [recovered] the count goes on, so a value swinging around the limit still counts. */
    fun update(at: Long, exceeded: Boolean, recovered: Boolean): Boolean {
        if (recovered || at - lastAt !in 0..maxGapMs) {
            since = null
            active = false
        }
        lastAt = at
        if (exceeded) {
            val start = since ?: at.also { since = it }
            if (at - start >= holdMs) active = true
        }
        return active
    }
}
