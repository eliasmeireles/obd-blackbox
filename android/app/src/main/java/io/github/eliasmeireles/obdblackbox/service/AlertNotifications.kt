package io.github.eliasmeireles.obdblackbox.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.domain.alerts.Alert
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.MainActivity

/** Critical alerts outside the app, in their own channel so the sound can be adjusted in Android. */
class AlertNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** Calling it again only updates the channel name to the current language. */
    fun createChannel() {
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, text(R.string.alert_channel), NotificationManager.IMPORTANCE_HIGH))
    }

    /** One notification per kind of alert; without the permission Android drops it. */
    fun show(alert: Alert, simulated: Boolean) {
        val app = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(context, OPEN_REQUEST, app, PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text(if (simulated) R.string.alert_title_simulation else R.string.alert_title))
            .setContentText(alert.message)
            .setCategory(CATEGORY_CAR_WARNING)
            // Without its own group, Android bundles it with the app's other notifications and silences it.
            .setGroup(CHANNEL_ID)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(alert.id.name, NOTIFICATION_ID, notification)
    }

    /** True when Android will not show the alerts: the app or this channel was turned off. */
    fun blocked(): Boolean = !manager.areNotificationsEnabled() ||
        manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE

    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    private companion object {
        /** Not public in the SDK. It keeps Android from muting the alert when many notifications arrive together. */
        const val CATEGORY_CAR_WARNING = "car_warning"
        const val CHANNEL_ID = "critical_alerts"
        const val NOTIFICATION_ID = 4
        const val OPEN_REQUEST = 40
    }
}
