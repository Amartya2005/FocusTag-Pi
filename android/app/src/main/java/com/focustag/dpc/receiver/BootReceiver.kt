package com.focustag.dpc.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focustag.dpc.FocusTagApp
import com.focustag.dpc.work.ReconcileWorker

/** After reboot/update: the Application re-asserts local policy; we reconnect. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as FocusTagApp
        ReconcileWorker.schedule(app)
        ReconcileWorker.runOnce(app)
        app.ensureHosting()
    }
}
