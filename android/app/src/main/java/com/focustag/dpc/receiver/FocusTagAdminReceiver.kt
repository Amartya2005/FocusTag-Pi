package com.focustag.dpc.receiver

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import com.focustag.dpc.FocusTagApp

/**
 * Optional managed-device path. When provisioned as Device Owner via QR, the
 * provisioning admin-extras bundle may carry the hub address and pairing code.
 */
class FocusTagAdminReceiver : DeviceAdminReceiver() {
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        @Suppress("DEPRECATION")
        val extras = intent.getParcelableExtra<PersistableBundle>(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE)
        PendingEnrollment.save(context, extras)
        (context.applicationContext as FocusTagApp).onCapabilityMaybeChanged()
    }

    override fun onEnabled(context: Context, intent: Intent) {
        (context.applicationContext as FocusTagApp).onCapabilityMaybeChanged()
    }

    override fun onDisabled(context: Context, intent: Intent) {
        (context.applicationContext as FocusTagApp).onCapabilityMaybeChanged()
    }
}

/** Hub address + code handed over by provisioning or an enrollment link. */
object PendingEnrollment {
    private const val PREFS = "focustag_pending_enroll"
    const val KEY_SERVER = "focustag_server"
    const val KEY_CODE = "focustag_code"

    fun save(ctx: Context, extras: PersistableBundle?) {
        val server = extras?.getString(KEY_SERVER) ?: return
        save(ctx, server, extras.getString(KEY_CODE))
    }

    fun save(ctx: Context, server: String, code: String?) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SERVER, server).putString(KEY_CODE, code).apply()
    }

    fun take(ctx: Context): Pair<String, String?>? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val server = p.getString(KEY_SERVER, null) ?: return null
        val code = p.getString(KEY_CODE, null)
        p.edit().clear().apply()
        return server to code
    }
}
