package com.focustag.dpc.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Help
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.focustag.dpc.FocusTagApp
import com.focustag.dpc.enforce.Capabilities
import com.focustag.dpc.receiver.PendingEnrollment
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as FocusTagApp
    private val prefill = mutableStateOf<Pair<String, String?>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readEnrollLink(intent)
        if (prefill.value == null) prefill.value = PendingEnrollment.take(this)
        setContent { FocusTagTheme { Root(app, prefill.value) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readEnrollLink(intent)
    }

    override fun onStart() {
        super.onStart()
        // While the app is open it also hosts the channel, so status is live.
        app.channel.acquire(HOST)
    }

    override fun onStop() {
        app.channel.release(HOST)
        super.onStop()
    }

    /** focustag://enroll?server=https%3A%2F%2F192.168.50.10%3A8443&code=ABCD-EFGH-JKLM */
    private fun readEnrollLink(intent: Intent?) {
        val data: Uri = intent?.data ?: return
        if (data.scheme == "focustag" && data.host == "enroll") {
            val server = data.getQueryParameter("server") ?: return
            prefill.value = server to data.getQueryParameter("code")
        }
    }

    private companion object {
        const val HOST = "activity"
    }
}

private enum class Tab(val label: String) { STATUS("Status"), APPS("Apps"), SETUP("Setup"), HELP("Help") }

@Composable
private fun Root(app: FocusTagApp, prefill: Pair<String, String?>?) {
    val consent by app.store.consent.collectAsState(initial = null)
    val enrollment by app.store.enrollment.collectAsState(initial = null)
    val state by app.store.state.collectAsState(initial = null)
    // Capability is re-read whenever the student comes back from Settings.
    var capTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        capTick++
        app.onCapabilityMaybeChanged()
    }
    val cap = remember(capTick) { Capabilities.current(app) }

    when {
        consent == null -> Unit // loading
        consent == false -> ConsentScreen(onAccept = { app.appScope.launch { app.store.setConsent(true) } })
        enrollment == null -> EnrollScreen(app, prefill)
        else -> {
            var tab by rememberSaveable { mutableStateOf(if (cap.enforcementActive) Tab.STATUS else Tab.SETUP) }
            Scaffold(bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = {
                                Icon(when (t) {
                                    Tab.STATUS -> Icons.Outlined.Home
                                    Tab.APPS -> Icons.Outlined.Apps
                                    Tab.SETUP -> Icons.Outlined.Settings
                                    Tab.HELP -> Icons.Outlined.Help
                                }, null)
                            },
                            label = { Text(t.label) },
                        )
                    }
                }
            }) { pad ->
                val m = Modifier.padding(pad)
                val st = state ?: return@Scaffold
                val enr = enrollment ?: return@Scaffold
                when (tab) {
                    Tab.STATUS -> StatusScreen(app, enr, st, cap, m, onFixSetup = { tab = Tab.SETUP })
                    Tab.APPS -> PolicyScreen(app, st, cap, m)
                    Tab.SETUP -> SetupScreen(app, cap, m)
                    Tab.HELP -> HelpScreen(app, enr, st, cap, m)
                }
            }
        }
    }
}
