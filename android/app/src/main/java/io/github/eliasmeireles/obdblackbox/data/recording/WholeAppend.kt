package io.github.eliasmeireles.obdblackbox.data.recording

import java.io.File
import java.io.FileOutputStream

/** Appends all of [text] or, when it fails, leaves the file as it was: half a line would corrupt the next one. */
internal fun File.appendWhole(text: String, sync: Boolean = false) {
    parentFile?.mkdirs()
    FileOutputStream(this, true).use { output ->
        val previousSize = output.channel.size()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            if (sync) output.fd.sync()
        } catch (e: Exception) {
            runCatching { output.channel.truncate(previousSize) }
            throw e
        }
    }
}
