package io.github.eliasmeireles.obdblackbox.service

import io.github.eliasmeireles.obdblackbox.i18n.AppLocales
import io.github.eliasmeireles.obdblackbox.i18n.text
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.ObdBlackBoxApp
import io.github.eliasmeireles.obdblackbox.data.IdleSource
import io.github.eliasmeireles.obdblackbox.data.SourceStatus
import io.github.eliasmeireles.obdblackbox.ui.MainActivity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps reading, recording and uploading while the screen is off or the app is in background. */
class MonitorService : Service() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppLocales.wrap(newBase))
    }

    private val container get() = (application as ObdBlackBoxApp).container
    private val scope = MainScope()
    private var state = R.string.monitor_searching

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        container.start()
        scope.launch { followState() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun followState() {
        container.monitor
            .flatMapLatest { monitor -> monitor.source.status.map { monitorState(it, monitor.source !is IdleSource, container.uploadPolicy.enabled) } }
            .distinctUntilChanged()
            .collect {
                state = it
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
            }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // With the start id, a request to start that arrived later wins.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startInForeground()
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        container.stop()
        super.onDestroy()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, text(R.string.msg_monitoramento), NotificationManager.IMPORTANCE_LOW))
        (application as ObdBlackBoxApp).container.alertNotifications.createChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(text(R.string.app_name))
            .setContentText(text(state))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, text(R.string.monitor_stop), stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "monitor"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "io.github.eliasmeireles.obdblackbox.STOP_MONITOR"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, MonitorService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorService::class.java))
        }
    }
}

/** What the notification says: it only claims to record while the car answers. */
internal fun monitorState(status: SourceStatus, hasSource: Boolean, uploads: Boolean): Int = when {
    !hasSource -> R.string.monitor_no_adapter
    status == SourceStatus.Simulated || (status as? SourceStatus.Connected)?.simulatedCar == true -> R.string.monitor_simulation
    (status as? SourceStatus.Connected)?.bus == "silent" -> R.string.monitor_car_off
    // Until the bus is reported as ok the adapter answered, but the car may still be off.
    (status as? SourceStatus.Connected)?.bus != "ok" -> R.string.monitor_searching
    uploads -> R.string.msg_gravando_e_enviando_os_dados_do_carro
    else -> R.string.msg_gravando_os_dados_do_carro_no_celular
}
