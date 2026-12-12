package com.focustag.dpc

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.content.Intent
import com.focustag.dpc.data.ClaimRequest
import com.focustag.dpc.data.EnforcementState
import com.focustag.dpc.data.Enrollment
import com.focustag.dpc.data.SecureStore
import com.focustag.dpc.data.StateStore
import com.focustag.dpc.enforce.Capabilities
import com.focustag.dpc.enforce.EnforcementEngine
import com.focustag.dpc.enforce.Inventory
import com.focustag.dpc.net.ApiClient
import com.focustag.dpc.net.CommandChannel
import com.focustag.dpc.service.ConnectionService
import com.focustag.dpc.work.ReconcileWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FocusTagApp : Application() {
    lateinit var store: StateStore
        private set
    lateinit var secure: SecureStore
        private set
    lateinit var api: ApiClient
        private set
    lateinit var engine: EnforcementEngine
        private set
    lateinit var channel: CommandChannel
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        store = StateStore(this)
        secure = SecureStore(this)
        api = ApiClient()
        engine = EnforcementEngine(this, store)
        channel = CommandChannel(this)
        createNotificationChannel()
        ReconcileWorker.schedule(this)
        // Re-assert the last persisted policy after reboot / process death (PRD 11.3).
        appScope.launch { engine.reassert() }
        ensureHosting()
    }

    /** Device Owner phones host the channel in a foreground service. */
    fun ensureHosting() {
        if (Capabilities.isDeviceOwner(this)) {
            ContextCompat.startForegroundService(this, Intent(this, ConnectionService::class.java))
        }
    }

    /**
     * Accessibility toggled, Device Owner changed, app resumed: re-check, tell
     * the Pi promptly. If blocking was turned off the dashboard shows the
     * student's enforcement as UNAVAILABLE.
     */
    fun onCapabilityMaybeChanged() {
        appScope.launch {
            engine.reassert()?.let { channel.deliverAck(it) }
            if (!channel.heartbeatNow()) ReconcileWorker.runOnce(this@FocusTagApp)
        }
    }

    suspend fun enroll(serverUrlRaw: String, code: String) {
        val serverUrl = normalizeServer(serverUrlRaw)
        val cap = Capabilities.current(this)
        val resp = api.claim(
            serverUrl,
            ClaimRequest(
                pairingCode = code.trim().uppercase(),
                model = Build.MODEL,
                manufacturer = Build.MANUFACTURER,
                androidVersion = Build.VERSION.RELEASE,
                sdkInt = Build.VERSION.SDK_INT,
                appVersion = appVersion(),
                deviceOwner = cap.deviceOwner,
                enforcementMode = cap.enforcementMode,
                enforcementActive = cap.enforcementActive,
            )
        )
        secure.putToken(resp.deviceToken)
        store.saveEnrollment(
            Enrollment(
                serverUrl = serverUrl,
                deviceId = resp.deviceId,
                studentName = resp.student.displayName,
                commandPublicKey = resp.commandPublicKey,
                siteName = resp.siteName,
                heartbeatIntervalS = resp.heartbeatIntervalS,
            )
        )
        store.saveState(EnforcementState(serverEpoch = resp.serverEpoch))
        runCatching { uploadInventory() }
        channel.reconnect()
        ReconcileWorker.runOnce(this)
    }

    suspend fun uploadInventory() {
        val e = store.enrollmentNow() ?: return
        val t = secure.token() ?: return
        api.inventory(e.serverUrl, e.deviceId, t, Inventory.collect(this))
        store.updateState { it.copy(lastInventoryAt = System.currentTimeMillis()) }
    }

    fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        ch.description = getString(R.string.channel_desc)
        nm.createNotificationChannel(ch)
    }

    companion object {
        const val CHANNEL_ID = "focustag_connection"

        /** Only HTTPS is accepted; a bare host gets https:// and the default port. */
        fun normalizeServer(raw: String): String {
            var s = raw.trim().trimEnd('/')
            require(s.isNotEmpty()) { "Server address is required" }
            if (s.startsWith("http://", ignoreCase = true)) {
                throw IllegalArgumentException("Plain HTTP is not allowed. Use the https:// address of the FocusTag hub.")
            }
            if (!s.startsWith("https://", ignoreCase = true)) s = "https://$s"
            return s
        }
    }
}
