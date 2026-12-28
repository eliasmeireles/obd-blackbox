package io.github.eliasmeireles.obdblackbox.data.trips

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.i18n.text
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Hands trip files to the Android share sheet; the app itself sends nothing. */
class TripSharing(private val context: Context) {
    fun intent(files: List<File>): Intent {
        val uris = files.map { FileProvider.getUriForFile(context, "${context.packageName}.files", it) }
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
        }
        send.setType(if (files.all { it.extension == "csv" }) "text/csv" else "*/*")
            .putExtra(Intent.EXTRA_SUBJECT, text(R.string.trip_share_subject))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, text(R.string.trip_share_title)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
