package com.focustag.dpc.enforce

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import com.focustag.dpc.data.Capability
import com.focustag.dpc.receiver.FocusTagAdminReceiver

object Modes {
    const val ACCESSIBILITY = "ACCESSIBILITY"
    const val DEVICE_OWNER = "DEVICE_OWNER"
}

object Issues {
    const val ACCESSIBILITY_DISABLED = "ACCESSIBILITY_SERVICE_DISABLED"
    const val ACCESSIBILITY_NOT_BOUND = "ACCESSIBILITY_SERVICE_NOT_RUNNING"
}

/**
 * Works out how (and whether) this phone can block right now (ADR-009).
 * Device Owner is used when held; otherwise the Accessibility service.
 */
object Capabilities {
    fun isDeviceOwner(ctx: Context): Boolean =
        ctx.getSystemService(DevicePolicyManager::class.java)?.isDeviceOwnerApp(ctx.packageName) == true

    fun adminComponent(ctx: Context) = ComponentName(ctx, FocusTagAdminReceiver::class.java)

    fun accessibilityEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(ctx, BlockerAccessibilityService::class.java)
        return enabled.split(':').any {
            ComponentName.unflattenFromString(it)?.let { c -> c == me } == true
        }
    }

    fun batteryOptimizationIgnored(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true

    fun current(ctx: Context): Capability {
        if (isDeviceOwner(ctx)) {
            return Capability(Modes.DEVICE_OWNER, enforcementActive = true, enforcementIssue = null, deviceOwner = true)
        }
        val enabled = accessibilityEnabled(ctx)
        val issue = when {
            !enabled -> Issues.ACCESSIBILITY_DISABLED
            !BlockState.accessibilityConnected -> Issues.ACCESSIBILITY_NOT_BOUND
            else -> null
        }
        // Enabled-in-settings is what makes blocking possible; the system binds
        // the service shortly after. Report "not running" as an issue but still
        // capable so a just-booted phone does not flap to UNAVAILABLE.
        return Capability(Modes.ACCESSIBILITY, enforcementActive = enabled, enforcementIssue = issue, deviceOwner = false)
    }
}
