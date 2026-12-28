package io.github.eliasmeireles.obdblackbox.data.recording

import java.io.File

/** ECU readings of one session, one JSON per line. The file only exists once there is a reading. */
class DiagnosticFile(private val file: File) {
    /** Returns only after the reading reached the disk: the trouble codes may be erased from the car right after. */
    fun append(json: String) = file.appendWhole("$json\n", sync = true)
}
