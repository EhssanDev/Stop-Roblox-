package dev.ehssan.stoproblox

import android.content.Context
import android.content.Intent
import com.google.firebase.firestore.FieldValue

/** Child phone: reports which apps are installed so the parent can pick extra apps to control. */
object Apps {
    fun launchable(c: Context): List<Pair<String, String>> {
        val pm = c.packageManager
        val home = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
        val l = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        return l.filter {
            it.first != c.packageName && it.first !in home && !it.first.startsWith("com.roblox") && it.first != "com.android.settings"
        }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
    }

    fun label(c: Context, pkg: String): String {
        if (pkg.startsWith("com.roblox")) return "Roblox"
        return try {
            val pm = c.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    /** Uploads the installed-app list when it changed (checked at most once an hour). Call after sign-in. */
    fun sync(c: Context) {
        if (St.role(c) != "child" || St.kid(c).isEmpty() || !Cloud.configured) return
        val p = St.prefs(c)
        val now = System.currentTimeMillis()
        if (now - p.getLong("apps_ts", 0) < 3_600_000L) return
        p.edit().putLong("apps_ts", now).apply()
        try {
            val list = launchable(c).map { it.first + "|" + it.second }
            val h = list.joinToString("\n").hashCode()
            if (h == p.getInt("apps_hash", 0) && p.getBoolean("apps_ok", false)) return
            Cloud.kid(c).collection("meta").document("apps")
                .set(mapOf("list" to list, "ts" to FieldValue.serverTimestamp()))
                .addOnSuccessListener { p.edit().putInt("apps_hash", h).putBoolean("apps_ok", true).apply() }
                .addOnFailureListener { p.edit().putLong("apps_ts", 0).apply() }
        } catch (e: Exception) {
        }
    }
}
