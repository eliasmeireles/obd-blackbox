package io.github.eliasmeireles.obdblackbox.data.recording

import java.io.File
import java.io.FileOutputStream

/** ECU readings of one session, one JSON per line. The file only exists once there is a reading. */
class DiagnosticFile(private val file: File) {
    /** Returns only after the reading reached the disk: the trouble codes may be erased from the car right after. */
    fun append(json: String) {
        FileOutputStream(file, true).use { output ->
            val previousSize = output.channel.size()
            try {
                output.write("$json\n".toByteArray(Charsets.UTF_8))
                output.fd.sync()
            } catch (e: Exception) {
                // Half a line would corrupt the next reading.
                runCatching { output.channel.truncate(previousSize) }
                throw e
            }
        }
    }
}
