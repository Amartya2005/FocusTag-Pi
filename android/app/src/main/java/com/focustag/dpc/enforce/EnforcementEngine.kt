package com.focustag.dpc.enforce

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.focustag.dpc.data.EnforcementState
import com.focustag.dpc.data.FailedPackage
import com.focustag.dpc.data.PackageResult
import com.focustag.dpc.data.PolicyAck
import com.focustag.dpc.data.PolicyCommand
import com.focustag.dpc.data.StateStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Applies the complete desired block set for one command (PRD 7.4):
 *  1-2. verify signature and sequence (reject old/forged commands)
 *  3.   confirm enforcement capability; never claim success without it
 *  4.   diff against the previously persisted FocusTag-managed set
 *  5.   restrict new_set; release only (old_set - new_set) that FocusTag owns
 *  6.   persist new state
 *  7.   build the ACK with per-package outcomes
 */
class EnforcementEngine(private val ctx: Context, private val store: StateStore) {
    private val mutex = Mutex()

    sealed interface Outcome {
        data class Applied(val ack: PolicyAck) : Outcome
        /** Same command delivered again: re-send the stored ACK (lost-ACK recovery). */
        data class Repeat(val ack: PolicyAck) : Outcome
        data class Rejected(val reason: String, val ack: PolicyAck?) : Outcome
    }

    suspend fun apply(cmd: PolicyCommand, pinnedKey: String, expectedDeviceId: String): Outcome = mutex.withLock {
        val prev = store.stateNow()
        val cap = Capabilities.current(ctx)

        if (cmd.deviceId != expectedDeviceId || !CommandVerifier.verify(cmd, pinnedKey)) {
            // Forged or mis-addressed: do not touch restrictions. Report FAILED so
            // the dashboard never shows APPLIED for it.
            val ack = buildAck(cmd, "FAILED", emptyList(), emptyList(),
                listOf(FailedPackage("*", "INVALID_SIGNATURE")), cap.enforcementMode, cap.enforcementActive, cap.enforcementIssue)
            return Outcome.Rejected("INVALID_SIGNATURE", ack)
        }
        val newEpoch = cmd.serverEpoch > prev.serverEpoch && prev.serverEpoch != 0
        if (!newEpoch && cmd.sequence <= prev.lastAppliedSequence) {
            if (cmd.commandId == prev.lastCommandId && prev.lastAck != null) return Outcome.Repeat(prev.lastAck)
            return Outcome.Rejected("STALE_SEQUENCE", null)
        }

        val protected = protectedPackages()
        val desired = cmd.desiredBlockedPackages.toSet()
        val rejectedProtected = desired.filter { it in protected }
        val newSet = desired - protected
        val notInstalled = newSet.filterNot { isInstalled(it) }
        val failed = rejectedProtected.map { FailedPackage(it, "PROTECTED_PACKAGE") }.toMutableList()

        val applied: List<String>
        if (cap.enforcementMode == Modes.DEVICE_OWNER) {
            val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
            val admin = Capabilities.adminComponent(ctx)
            val toSuspend = (newSet - notInstalled.toSet()).toTypedArray()
            // Release only packages FocusTag itself suspended earlier (PRD 7.5).
            val toRelease = (prev.managedBlocked - newSet).filter { isInstalled(it) }.toTypedArray()
            val failedRelease = if (toRelease.isNotEmpty()) dpm.setPackagesSuspended(admin, toRelease, false) else emptyArray<String>()
            val failedSuspend = if (toSuspend.isNotEmpty()) dpm.setPackagesSuspended(admin, toSuspend, true) else emptyArray<String>()
            failedSuspend.forEach { failed += FailedPackage(it, "SUSPENSION_REJECTED") }
            failedRelease.forEach { failed += FailedPackage(it, "RELEASE_REJECTED") }
            applied = toSuspend.filterNot { it in failedSuspend }
        } else {
            // Accessibility mode: the block list *is* the enforcement. Keep every
            // desired package (incl. not-yet-installed ones, which will be blocked
            // if installed later) and report not-installed ones honestly (AT-36).
            applied = if (cap.enforcementActive) newSet.filterNot { it in notInstalled } else emptyList()
        }

        val overall = when {
            !cap.enforcementActive -> "UNAVAILABLE"
            failed.isNotEmpty() || notInstalled.isNotEmpty() -> "PARTIAL"
            else -> "APPLIED"
        }
        val managed = if (cap.enforcementMode == Modes.DEVICE_OWNER) applied.toSet() else newSet
        val results = newSet.map { p ->
            when {
                p in notInstalled -> PackageResult(p, "NOT_INSTALLED")
                failed.any { it.`package` == p } -> PackageResult(p, "FAILED", failed.first { it.`package` == p }.reason)
                !cap.enforcementActive -> PackageResult(p, "UNSUPPORTED", cap.enforcementIssue)
                else -> PackageResult(p, "RESTRICTED")
            }
        } + rejectedProtected.map { PackageResult(it, "FAILED", "PROTECTED_PACKAGE") }

        val ack = buildAck(cmd, overall, applied, notInstalled, failed, cap.enforcementMode, cap.enforcementActive,
            cap.enforcementIssue)
        val now = System.currentTimeMillis()
        store.saveState(
            prev.copy(
                lastAppliedSequence = cmd.sequence,
                lastCommandId = cmd.commandId,
                serverEpoch = cmd.serverEpoch,
                zoneId = cmd.zoneId,
                zoneName = cmd.zoneName,
                policyId = cmd.policyId,
                policyVersion = cmd.policyVersion,
                managedBlocked = managed,
                packageResults = results,
                lastStatus = overall,
                lastAppliedAt = now,
                lastSyncAt = now,
                lastAck = ack,
            )
        )
        BlockState.set(if (cap.enforcementMode == Modes.ACCESSIBILITY) managed else emptySet(), cmd.zoneName)
        if (cap.enforcementMode == Modes.ACCESSIBILITY) BlockerAccessibilityService.enforceNow()
        Outcome.Applied(ack)
    }

    /**
     * After reboot / process start / capability regained: re-assert the last
     * persisted desired state locally (PRD 11.3, AT-14) and, if capability
     * changed since the last ACK, return a fresh ACK for the same command.
     */
    suspend fun reassert(): PolicyAck? = mutex.withLock {
        val st = store.stateNow()
        val cap = Capabilities.current(ctx)
        if (cap.enforcementMode == Modes.DEVICE_OWNER && st.managedBlocked.isNotEmpty()) {
            val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
            val installed = st.managedBlocked.filter { isInstalled(it) }.toTypedArray()
            if (installed.isNotEmpty()) dpm.setPackagesSuspended(Capabilities.adminComponent(ctx), installed, true)
            BlockState.set(emptySet(), st.zoneName)
        } else {
            BlockState.set(st.managedBlocked, st.zoneName)
        }
        val last = st.lastAck ?: return@withLock null
        if (last.enforcementActive == cap.enforcementActive && last.enforcementMode == cap.enforcementMode) {
            return@withLock null
        }
        val notInstalled = st.managedBlocked.filterNot { isInstalled(it) }
        val overall = when {
            !cap.enforcementActive -> "UNAVAILABLE"
            notInstalled.isNotEmpty() || last.failedPackages.isNotEmpty() -> "PARTIAL"
            else -> "APPLIED"
        }
        val ack = last.copy(
            overallStatus = overall,
            appliedPackages = if (cap.enforcementActive) st.managedBlocked.filterNot { it in notInstalled } else emptyList(),
            notInstalledPackages = notInstalled,
            enforcementMode = cap.enforcementMode,
            enforcementActive = cap.enforcementActive,
            enforcementIssue = cap.enforcementIssue,
            deviceOwner = cap.deviceOwner,
            appliedAt = isoNow(),
        )
        store.saveState(st.copy(lastAck = ack, lastStatus = overall))
        ack
    }

    private fun buildAck(
        cmd: PolicyCommand, status: String, applied: List<String>, notInstalled: List<String>,
        failed: List<FailedPackage>, mode: String, active: Boolean, issue: String?,
    ) = PolicyAck(
        commandId = cmd.commandId,
        sequence = cmd.sequence,
        overallStatus = status,
        appliedPackages = applied.sorted(),
        notInstalledPackages = notInstalled.sorted(),
        failedPackages = failed,
        deviceOwner = mode == Modes.DEVICE_OWNER,
        enforcementMode = mode,
        enforcementActive = active,
        enforcementIssue = issue,
        appliedAt = isoNow(),
    )

    private fun isInstalled(pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Never restrict ourselves, the launcher(s), dialer, settings or system UI (PRD 11.3). */
    private fun protectedPackages(): Set<String> {
        val pm = ctx.packageManager
        val out = mutableSetOf(
            ctx.packageName, "android", "com.android.systemui", "com.android.settings", "com.android.phone",
            "com.android.dialer", "com.google.android.dialer", "com.android.server.telecom",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.emergency",
        )
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        pm.queryIntentActivities(home, 0).forEach { out += it.activityInfo.packageName }
        val dial = Intent(Intent.ACTION_DIAL)
        pm.queryIntentActivities(dial, 0).forEach { out += it.activityInfo.packageName }
        return out
    }

    companion object {
        fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
    }
}
