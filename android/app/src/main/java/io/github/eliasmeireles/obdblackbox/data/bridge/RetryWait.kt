package io.github.eliasmeireles.obdblackbox.data.bridge

import kotlinx.coroutines.delay

/** How [BridgeSource] waits when the car has been away for long. */
interface RetryWait {
    /** False while someone is looking at the app: it keeps trying at the fast pace. */
    val mayRest: Boolean

    /** Waits [ms], possibly with the phone asleep. True when cut short by a sign that the car may be back. */
    suspend fun rest(ms: Long): Boolean

    companion object {
        val NEVER = object : RetryWait {
            override val mayRest = false
            override suspend fun rest(ms: Long): Boolean = delay(ms).let { false }
        }
    }
}
