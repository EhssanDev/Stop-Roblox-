package dev.ehssan.stoproblox

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import java.time.LocalDate

/** Child-phone brain: keeps the parent's rule locally, counts play time, reports status. */
object Enforcer {
    @Volatile var mode = "blocked"
    @Volatile var grant = 0L
    @Volatile var used = 0L
    @Volatile var playing = false
    @Volatile var playingApp = ""
    @Volatile var extra: Set<String> = emptySet()

    private var kidReg: ListenerRegistration? = null
    private var famReg: ListenerRegistration? = null
    private var lastTick = 0L
    private var acc = 0L
    private var lastSave = 0L
    private var lastPush = 0L
    private var today = ""
    private var todaySec = 0L
    private var wasPlaying = false
    var onUnlinked: (() -> Unit)? = null

    fun controlled(pkg: String) = pkg.startsWith("com.roblox") || extra.contains(pkg)
    fun remaining() = (grant - used).coerceAtLeast(0)
    fun allowed(): Boolean = when (mode) {
        "allowed" -> true
        "timed" -> grant - used > 0
        else -> false
    }

    fun load(c: Context) {
        val p = St.prefs(c)
        mode = p.getString("e_mode", "blocked") ?: "blocked"
        grant = p.getLong("e_grant", 0)
        used = p.getLong("e_used", 0)
        extra = (p.getStringSet("e_extra", emptySet()) ?: emptySet()).toSet()
        today = p.getString("e_today", "") ?: ""
        todaySec = p.getLong("e_todaySec", 0)
    }

    private fun save(c: Context) {
        St.prefs(c).edit().putString("e_mode", mode).putLong("e_grant", grant).putLong("e_used", used)
            .putStringSet("e_extra", HashSet(extra)).putString("e_today", today).putLong("e_todaySec", todaySec).apply()
    }

    fun start(c: Context) {
        val app = c.applicationContext
        load(app)
        if (St.role(app) != "child" || St.kid(app).isEmpty()) return
        Cloud.auth(app, { attach(app) }, { })
    }

    private fun attach(c: Context) {
        kidReg?.remove()
        famReg?.remove()
        kidReg = Cloud.kid(c).addSnapshotListener { s, _ ->
            if (s == null) return@addSnapshotListener
            if (s.exists()) {
                mode = s.getString("mode") ?: "blocked"
                grant = s.getLong("grantTotal") ?: 0
                val su = s.getLong("usedTotal") ?: 0
                if (su > used) used = su
                extra = (s.get("blockedPkgs") as? List<*>)?.mapNotNull { it as? String }?.toSet() ?: emptySet()
                save(c)
            } else if (!s.metadata.isFromCache) {
                // parent removed this child
                kidReg?.remove()
                famReg?.remove()
                St.clear(c)
                mode = "allowed"
                onUnlinked?.invoke()
            }
        }
        famReg = Cloud.family(c).addSnapshotListener { s, _ ->
            val h = s?.getString("pinHash")
            if (!h.isNullOrEmpty()) St.setPinHash(c, h)
        }
        push(c)
        Apps.sync(c)
    }

    /** Called once per second by the accessibility service. [fg] = Roblox is on screen. */
    fun tick(c: Context, fg: Boolean, pkg: String = "") {
        val now = SystemClock.elapsedRealtime()
        if (lastTick == 0L) lastTick = now
        acc += (now - lastTick).coerceAtMost(3000)
        lastTick = now
        val d = LocalDate.now().toString()
        if (d != today) {
            today = d
            todaySec = 0
        }
        playing = fg && allowed()
        val app = if (playing) Apps.label(c, pkg) else ""
        val appChanged = app != playingApp
        playingApp = app
        while (acc >= 1000) {
            acc -= 1000
            if (playing) {
                todaySec++
                if (mode == "timed") used++
            }
        }
        if (now - lastSave > 5000) {
            lastSave = now
            save(c)
        }
        if (playing != wasPlaying || (playing && appChanged)) {
            wasPlaying = playing
            push(c)
        } else if (playing && now - lastPush > 30_000) {
            push(c)
        }
    }

    fun a11yEnabled(c: Context): Boolean {
        val cn = ComponentName(c, GuardService::class.java)
        val s = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(cn.flattenToString()) || s.contains(cn.flattenToShortString())
    }

    fun adminActive(c: Context): Boolean =
        (c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).isAdminActive(ComponentName(c, AdminReceiver::class.java))

    private fun robloxInstalled(c: Context) = try {
        c.packageManager.getPackageInfo("com.roblox.client", 0)
        true
    } catch (e: Exception) {
        false
    }

    fun push(c: Context) {
        if (St.role(c) != "child" || St.kid(c).isEmpty() || !Cloud.configured) return
        lastPush = SystemClock.elapsedRealtime()
        try {
            val m = hashMapOf<String, Any>(
                "usedTotal" to used,
                "playingNow" to playing,
                "playingApp" to playingApp,
                "lastSeen" to FieldValue.serverTimestamp(),
                "a11yOn" to a11yEnabled(c),
                "adminOn" to adminActive(c),
                "robloxInstalled" to robloxInstalled(c),
                "todayDate" to today,
                "todaySec" to todaySec,
                "model" to (Build.MODEL ?: "")
            )
            Cloud.kid(c).set(m, SetOptions.merge())
        } catch (e: Exception) {
        }
    }
}
