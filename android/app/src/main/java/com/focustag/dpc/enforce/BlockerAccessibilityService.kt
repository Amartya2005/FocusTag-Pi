package com.focustag.dpc.enforce

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.focustag.dpc.FocusTagApp
import com.focustag.dpc.ui.BlockedActivity
import java.lang.ref.WeakReference

/**
 * ADR-009 enforcement: when a restricted app comes to the foreground, send the
 * student to the home screen and show a calm explanation. Reads only the
 * package name of the foreground window; never window content.
 *
 * While bound, this service also hosts the Pi command channel, because an
 * enabled accessibility service is kept running by the system far more
 * reliably than a background service on student-owned phones.
 */
class BlockerAccessibilityService : AccessibilityService() {

    private var lastBlockedPkg: String? = null
    private var lastBlockedAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = WeakReference(this)
        BlockState.accessibilityConnected = true
        val app = application as FocusTagApp
        app.channel.acquire(HOST)
        app.onCapabilityMaybeChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        currentForeground = pkg
        check(pkg)
    }

    private fun check(pkg: String) {
        if (pkg == packageName) return
        val active = BlockState.active.value
        if (pkg !in active.packages) return
        val now = System.currentTimeMillis()
        // Avoid relaunch storms if the app re-emits window events.
        if (pkg == lastBlockedPkg && now - lastBlockedAt < 800) return
        lastBlockedPkg = pkg
        lastBlockedAt = now
        performGlobalAction(GLOBAL_ACTION_HOME)
        // Bound accessibility services may start activities from the background.
        startActivity(
            Intent(this, BlockedActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(BlockedActivity.EXTRA_PACKAGE, pkg)
                .putExtra(BlockedActivity.EXTRA_ZONE, active.zoneName)
        )
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        if (!BlockState.accessibilityConnected) return
        BlockState.accessibilityConnected = false
        instance = null
        val app = application as FocusTagApp
        app.channel.release(HOST)
        // Tell the Pi straight away that blocking is no longer possible.
        app.onCapabilityMaybeChanged()
    }

    companion object {
        private const val HOST = "accessibility"
        private var instance: WeakReference<BlockerAccessibilityService>? = null

        @Volatile
        private var currentForeground: String? = null

        /** Re-check the app currently in front after a new policy arrives. */
        fun enforceNow() {
            val svc = instance?.get() ?: return
            val pkg = currentForeground ?: return
            android.os.Handler(android.os.Looper.getMainLooper()).post { svc.check(pkg) }
        }
    }
}
