package io.github.eliasmeireles.obdblackbox.data.recording

/** Why readings are not being stored on the phone. */
enum class RecordingProblem {
    NO_SPACE,
    OTHER;

    companion object {
        /** Files and SQLite only tell a full phone apart in the message. */
        private val noSpace = listOf("ENOSPC", "No space left", "disk is full")

        fun of(error: Throwable): RecordingProblem {
            val messages = generateSequence(error) { it.cause }.mapNotNull { it.message }
            return if (messages.any { message -> noSpace.any { it in message } }) NO_SPACE else OTHER
        }
    }
}
