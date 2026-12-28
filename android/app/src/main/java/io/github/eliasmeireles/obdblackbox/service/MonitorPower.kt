package io.github.eliasmeireles.obdblackbox.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import io.github.eliasmeireles.obdblackbox.data.bridge.RetryWait
import io.github.eliasmeireles.obdblackbox.data.logs.AppLog
import io.github.eliasmeireles.obdblackbox.data.logs.LogLevel
import kotlinx.coroutines.CompletableDeferred

/**
 * Keeps the processor awake while monitoring, except during a [rest], which ends with an alarm or as soon as something
 * suggests the car is back: the app opened, the phone charging, another Bluetooth device (car stereo) connected, or
 * Bluetooth switched on.
 */
class MonitorPower(
    private val context: Context,
    private val log: AppLog,
    private val adapterAddress: () -> String?,
) : RetryWait {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "obdblackbox:monitor").apply { setReferenceCounted(false) }
    private val alarm = PendingIntent.getBroadcast(context, 0, Intent(ACTION_RETRY).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
    private var resting: CompletableDeferred<Boolean>? = null
    private var monitoring = false
    private var onScreen = false

    override val mayRest: Boolean @Synchronized get() = !onScreen

    private val alarmReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = endRest(woken = false)
    }

    private val signReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (isSign(intent)) wake(intent.action.orEmpty().substringAfterLast('.'))
        }
    }

    /** [active]: there is a source to read. Turned off, nothing keeps the processor awake or listens for signs. */
    @Synchronized
    fun setMonitoring(active: Boolean) {
        if (active == monitoring) return
        monitoring = active
        if (active) {
            ContextCompat.registerReceiver(context, alarmReceiver, IntentFilter(ACTION_RETRY), ContextCompat.RECEIVER_NOT_EXPORTED)
            // Exported because the Bluetooth stack is not the system user; only the system can send these actions.
            val signs = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(context, signReceiver, signs, ContextCompat.RECEIVER_EXPORTED)
        } else {
            context.unregisterReceiver(alarmReceiver)
            context.unregisterReceiver(signReceiver)
        }
        updateLock()
    }

    @Synchronized
    fun setOnScreen(visible: Boolean) {
        onScreen = visible
        if (visible) wake("app opened")
    }

    override suspend fun rest(ms: Long): Boolean {
        val wait = CompletableDeferred<Boolean>()
        synchronized(this) {
            if (onScreen) return true
            resting = wait
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + ms, alarm)
            updateLock()
        }
        try {
            return wait.await()
        } finally {
            synchronized(this) { if (resting === wait) endRest(woken = false) }
        }
    }

    @Synchronized
    private fun wake(sign: String) {
        if (resting == null) return
        log.log(LogLevel.INFO, "source", "trying the car now: $sign")
        endRest(woken = true)
    }

    /** Takes the wake lock back before the alarm broadcast returns, so the phone cannot sleep again in between. */
    @Synchronized
    private fun endRest(woken: Boolean) {
        val wait = resting ?: return
        resting = null
        alarms.cancel(alarm)
        updateLock()
        wait.complete(woken)
    }

    private fun updateLock() {
        if (monitoring && resting == null) wakeLock.acquire() else wakeLock.release()
    }

    private fun isSign(intent: Intent): Boolean = when (intent.action) {
        // Our own failed attempts may connect the adapter for a moment; that must not restart the fast pace.
        BluetoothDevice.ACTION_ACL_CONNECTED -> {
            @Suppress("DEPRECATION")
            val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            device?.address != adapterAddress()
        }
        BluetoothAdapter.ACTION_STATE_CHANGED -> intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON
        else -> true
    }

    private companion object {
        const val ACTION_RETRY = "io.github.eliasmeireles.obdblackbox.RETRY"
    }
}
