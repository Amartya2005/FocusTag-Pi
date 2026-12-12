package com.focustag.dpc.enforce

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Launchable-app inventory reported to the Pi so admins pick real package
 * names (PRD 7.3). Identifiers and labels only; no usage data (PRD 15.3).
 */
object Inventory {
    fun collect(ctx: Context): JsonObject {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != ctx.packageName }
            .sortedBy { it.packageName }
        val deviceOwner = Capabilities.isDeviceOwner(ctx)
        return buildJsonObject {
            put("packages", buildJsonArray {
                apps.forEach { ai ->
                    add(buildJsonObject {
                        put("package_name", ai.packageName)
                        put("label", pm.getApplicationLabel(ai).toString())
                        val system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                        put("system", system)
                        // Accessibility mode can block any launchable app; Device Owner
                        // suspension may be refused for some system packages.
                        put("suspendable", !(deviceOwner && system))
                    })
                }
            })
        }
    }
}
