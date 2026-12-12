package com.focustag.dpc.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.focustag.dpc.FocusTagApp
import com.focustag.dpc.data.Capability
import com.focustag.dpc.data.EnforcementState
import com.focustag.dpc.data.Enrollment
import com.focustag.dpc.enforce.Capabilities
import com.focustag.dpc.enforce.Issues
import com.focustag.dpc.enforce.Modes
import com.focustag.dpc.net.ApiException
import com.focustag.dpc.net.CommandChannel
import com.focustag.dpc.work.ReconcileWorker
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ consent
/**
 * Institution notice + prominent disclosure for the Accessibility permission
 * (PRD 11.2 Consent/notices, 15.3). Shown before anything else.
 */
@Composable
fun ConsentScreen(onAccept: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Welcome to FocusTag", style = MaterialTheme.typography.headlineMedium, color = Teal)
        Text("Your institution uses FocusTag to keep some rooms distraction-free. Please read how it works.")
        Section("What it does") {
            Bullet("When you tap your card on a room's reader, that room's app policy is applied to this phone.")
            Bullet("Apps restricted in that room (for example YouTube or WhatsApp) are paused until you tap out or move to a room that allows them.")
            Bullet("Tapping the same reader again checks you out and removes FocusTag's restrictions.")
        }
        Section("Why it needs the Accessibility permission") {
            Bullet("FocusTag uses Android's Accessibility service only to see which app is open, so it can pause apps restricted in your current room.")
            Bullet("It does not read your screen content, messages, passwords, or anything you type.")
        }
        Section("What your institution can see") {
            Bullet("Your last tap-confirmed room and the time of the tap. This is not GPS or continuous location tracking.")
            Bullet("Which room policy is active on this phone and whether it was applied.")
            Bullet("The list of installed app names (package identifiers), so staff can choose which apps a room restricts.")
            Bullet("Whether FocusTag's blocking is currently switched on.")
        }
        Section("What it never collects") {
            Bullet("GPS location, contacts, messages, browsing history, photos, camera, microphone or app content.")
        }
        Text(
            "Your institution's device-use notice, data retention period and contact details are provided by your " +
                "administrator. If you have questions, ask them before continuing.",
            color = Muted, style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onAccept, modifier = Modifier.fillMaxWidth()) { Text("I understand and agree") }
    }
}

// ------------------------------------------------------------------ enrollment
@Composable
fun EnrollScreen(app: FocusTagApp, prefill: Pair<String, String?>?) {
    var server by remember { mutableStateOf(prefill?.first ?: "") }
    var code by remember { mutableStateOf(prefill?.second ?: "") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Pair this phone", style = MaterialTheme.typography.headlineMedium, color = Teal)
        Text("Scan the enrollment QR shown by your administrator with the camera, or type the details below.")
        OutlinedTextField(
            value = server, onValueChange = { server = it }, singleLine = true,
            label = { Text("FocusTag hub address") },
            placeholder = { Text("https://192.168.50.10:8443") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = code, onValueChange = { code = it.uppercase() }, singleLine = true,
            label = { Text("Pairing code") },
            placeholder = { Text("ABCD-EFGH-JKLM") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(enabled = !busy && server.isNotBlank(), onClick = {
                scope.launch {
                    testResult = try {
                        app.api.health(FocusTagApp.normalizeServer(server)); "Hub reachable"
                    } catch (e: Exception) {
                        "Cannot reach hub: ${e.message}"
                    }
                }
            }) { Text("Test connection") }
            Button(enabled = !busy && server.isNotBlank() && code.length >= 6, onClick = {
                busy = true
                message = null
                scope.launch {
                    message = try {
                        app.enroll(server, code)
                        null
                    } catch (e: ApiException) {
                        when (e.code) {
                            "INVALID_PAIRING_TOKEN" -> "That code is invalid, expired or already used. Ask for a new one."
                            "DEVICE_ALREADY_ACTIVE" -> "Another phone is already enrolled for you. Ask your administrator."
                            else -> e.message
                        }
                    } catch (e: IllegalArgumentException) {
                        e.message
                    } catch (e: Exception) {
                        "Could not reach the hub. Check you are on the campus Wi-Fi. (${e.message})"
                    }
                    busy = false
                }
            }) { Text(if (busy) "Pairing…" else "Pair phone") }
        }
        testResult?.let { Text(it, color = Muted) }
        message?.let { Text(it, color = Danger) }
    }
}

// ------------------------------------------------------------------ status
@Composable
fun StatusScreen(
    app: FocusTagApp, enr: Enrollment, st: EnforcementState, cap: Capability, modifier: Modifier,
    onFixSetup: () -> Unit,
) {
    val conn by app.channel.status.collectAsState()
    val ctx = LocalContext.current
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Hi ${enr.studentName.substringBefore(' ')}", style = MaterialTheme.typography.headlineSmall)

        if (!cap.enforcementActive) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF2F2))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("FocusTag needs to be switched on", fontWeight = FontWeight.SemiBold, color = Danger)
                    Text("Your institution requires FocusTag. Turn on its Accessibility permission so room policies can work. Your administrator can see when it is off.")
                    Button(onClick = onFixSetup) { Text("Fix now") }
                }
            }
        }

        val names = st.managedBlocked.map { labelFor(ctx.packageManager, it) }.sorted()
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF0FDFA))) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st.zoneName != null) {
                    Text("FocusTag is active in ${st.zoneName}", style = MaterialTheme.typography.titleLarge, color = Teal)
                    Text(
                        if (names.isEmpty()) "No apps are restricted by this room's policy."
                        else "${names.joinToString(", ")} ${if (names.size == 1) "is" else "are"} restricted by this room's policy."
                    )
                    Text("Tap the same reader again to check out.", color = Muted)
                } else {
                    Text("No active room", style = MaterialTheme.typography.titleLarge, color = Teal)
                    Text("FocusTag isn't restricting any apps right now. Tap your card on a room's reader when you enter.")
                }
                Text(
                    "Your institution can view your last tap-confirmed room and policy status. FocusTag does not track your location.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                KV("Hub connection", connLabel(conn))
                KV("Policy", st.policyId?.let { "$it v${st.policyVersion ?: "-"}" } ?: "None")
                KV("Enforcement", statusLabel(st.lastStatus))
                KV("Last sync", ago(st.lastSyncAt))
            }
        }
        OutlinedButton(onClick = { ReconcileWorker.runOnce(app); app.channel.reconnect() }) { Text("Sync now") }
    }
}

// ------------------------------------------------------------------ policy
@Composable
fun PolicyScreen(app: FocusTagApp, st: EnforcementState, cap: Capability, modifier: Modifier) {
    val ctx = LocalContext.current
    Column(modifier.fillMaxSize().padding(20.dp)) {
        Text("Room app policy", style = MaterialTheme.typography.headlineSmall)
        Text(
            st.zoneName?.let { "${it} · ${st.policyId ?: ""} v${st.policyVersion ?: "-"}" } ?: "No active room",
            color = Muted,
        )
        Spacer(Modifier.height(12.dp))
        if (st.packageResults.isEmpty()) {
            Text("No apps are currently restricted by FocusTag.")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(st.packageResults, key = { it.packageName }) { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val (icon, tint) = when (r.status) {
                        "RESTRICTED" -> Icons.Outlined.CheckCircle to Ok
                        "NOT_INSTALLED" -> Icons.Outlined.RadioButtonUnchecked to Muted
                        else -> Icons.Outlined.ErrorOutline to Danger
                    }
                    Icon(icon, null, tint = tint)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(labelFor(ctx.packageManager, r.packageName), fontWeight = FontWeight.Medium)
                        Text(r.packageName, color = Muted, style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace)
                    }
                    Text(
                        when (r.status) {
                            "RESTRICTED" -> "Restricted"
                            "NOT_INSTALLED" -> "Not installed"
                            "UNSUPPORTED" -> "Not active"
                            else -> "Failed"
                        },
                        color = tint, style = MaterialTheme.typography.labelMedium,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

// ------------------------------------------------------------------ setup
@SuppressLint("BatteryLife")
@Composable
fun SetupScreen(app: FocusTagApp, cap: Capability, modifier: Modifier) {
    val ctx = LocalContext.current
    val a11yOn = cap.enforcementMode == Modes.DEVICE_OWNER || Capabilities.accessibilityEnabled(ctx)
    val batteryOk = Capabilities.batteryOptimizationIgnored(ctx)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Set up FocusTag", style = MaterialTheme.typography.headlineSmall)
        if (cap.enforcementMode == Modes.DEVICE_OWNER) {
            Text("This phone is managed by your institution. No setup is needed.", color = Ok)
            return@Column
        }
        Step(
            done = a11yOn,
            title = "1. Turn on the FocusTag Accessibility permission",
            body = "Open Accessibility settings, choose \"Installed apps\" or \"Downloaded apps\", select " +
                "\"FocusTag zone app policy\" and switch it on.",
        ) {
            Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Text("Open Accessibility settings")
            }
        }
        if (!a11yOn && Build.VERSION.SDK_INT >= 33) {
            Step(
                done = false,
                title = "Switch greyed out?",
                body = "Android blocks this setting for apps installed outside the Play Store until you allow it: " +
                    "open App info, tap the ⋮ menu (top right), choose \"Allow restricted settings\", then try step 1 again.",
            ) {
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", ctx.packageName, null)))
                }) { Text("Open App info") }
            }
        }
        Step(
            done = batteryOk,
            title = "2. Let FocusTag run in the background",
            body = "Stops the battery saver from closing FocusTag, so room policies arrive on time.",
        ) {
            OutlinedButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", ctx.packageName, null)))
            }) { Text("Allow background use") }
        }
        Text(
            "Some phone brands (for example Xiaomi, Oppo, Vivo, Samsung) have extra battery or \"auto-start\" settings. " +
                "If FocusTag keeps switching off, ask your administrator for the guide for your phone.",
            color = Muted, style = MaterialTheme.typography.bodySmall,
        )
        if (cap.enforcementIssue == Issues.ACCESSIBILITY_NOT_BOUND && a11yOn) {
            Text("The permission is on but the service hasn't started yet. If this persists, switch it off and on again.",
                color = Amber)
        }
    }
}

// ------------------------------------------------------------------ help / diagnostics
@Composable
fun HelpScreen(app: FocusTagApp, enr: Enrollment, st: EnforcementState, cap: Capability, modifier: Modifier) {
    val conn by app.channel.status.collectAsState()
    val err by app.channel.lastError.collectAsState()
    var test by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Help & diagnostics", style = MaterialTheme.typography.headlineSmall)
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                KV("Support code", enr.deviceId.take(8).uppercase())
                KV("Student", enr.studentName)
                KV("Hub", enr.serverUrl)
                KV("Connection", connLabel(conn))
                err?.let { KV("Last error", it) }
                KV("Blocking mode", if (cap.enforcementMode == Modes.DEVICE_OWNER) "Managed device" else "Accessibility")
                KV("Blocking active", if (cap.enforcementActive) "Yes" else "No")
                cap.enforcementIssue?.let { KV("Issue", it) }
                KV("Last command #", st.lastAppliedSequence.toString())
                KV("Last ACK", st.lastAck?.let { "${it.overallStatus} · ${it.appliedAt}" } ?: "—")
                KV("App version", app.appVersion())
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    test = try { app.api.health(enr.serverUrl); "Hub reachable over TLS" }
                    catch (e: Exception) { "Failed: ${e.message}" }
                }
            }) { Text("Test hub connection") }
            OutlinedButton(onClick = { app.channel.reconnect(); ReconcileWorker.runOnce(app) }) { Text("Reconnect") }
        }
        test?.let { Text(it, color = Muted) }
        Text(
            "If something looks wrong, show this screen and your support code to your administrator.",
            color = Muted, style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ------------------------------------------------------------------ bits
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun Bullet(text: String) {
    Row { Text("•  ", color = Teal); Text(text) }
}

@Composable
private fun KV(k: String, v: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(k, color = Muted, modifier = Modifier.weight(0.45f))
        Text(v, modifier = Modifier.weight(0.55f))
    }
}

@Composable
private fun Step(done: Boolean, title: String, body: String, action: @Composable () -> Unit) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null,
                    tint = if (done) Ok else Muted)
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.SemiBold)
            }
            Text(body)
            if (!done) action()
        }
    }
}

private fun labelFor(pm: PackageManager, pkg: String): String = try {
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (e: PackageManager.NameNotFoundException) {
    pkg
}

private fun connLabel(s: CommandChannel.Status) = when (s) {
    CommandChannel.Status.CONNECTED -> "Connected"
    CommandChannel.Status.CONNECTING -> "Connecting…"
    CommandChannel.Status.WAITING_RETRY -> "Offline – retrying (last policy stays active)"
    CommandChannel.Status.AUTH_FAILED -> "Not authorised – contact your administrator"
    CommandChannel.Status.NOT_ENROLLED -> "Not paired"
    CommandChannel.Status.IDLE -> "Background sync"
}

private fun statusLabel(s: String?) = when (s) {
    "APPLIED" -> "Applied"
    "PARTIAL" -> "Partly applied"
    "UNAVAILABLE" -> "Not active – blocking is switched off"
    "FAILED" -> "Failed"
    null -> "Waiting for first policy"
    else -> s
}

private fun ago(t: Long?): String =
    t?.let { DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() }
        ?: "Never"
