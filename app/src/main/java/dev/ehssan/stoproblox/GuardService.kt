package dev.ehssan.stoproblox

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class GuardService : AccessibilityService() {
    override fun attachBaseContext(b: android.content.Context) {
        super.attachBaseContext(Lang.wrap(b))
    }

    private val h = Handler(Looper.getMainLooper())
    private var cur = ""
    private var lastKick = 0L
    private var lastToast = 0L
    private var warned5 = false
    private var warned1 = false

    private val ticker = object : Runnable {
        override fun run() {
            try {
                step()
            } catch (e: Exception) {
            }
            h.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (St.unlockUntil(this) < System.currentTimeMillis() + 120_000) St.setUnlock(this, System.currentTimeMillis() + 120_000)
        Enforcer.start(this)
        HeartbeatReceiver.schedule(this)
        h.removeCallbacks(ticker)
        h.post(ticker)
    }

    private fun ignored(pkg: String): Boolean =
        pkg == "com.android.systemui" || pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg == "android"

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (ignored(pkg)) return
        cur = pkg
        if (Enforcer.controlled(pkg) && !Enforcer.allowed()) kick()
        else if (guardSettings(pkg)) goHome(getString(R.string.toast_settings))
    }

    /** Stops kids from opening this app's own settings/uninstall pages unless a parent unlocked them. */
    private fun guardSettings(pkg: String): Boolean {
        if (St.role(this) != "child") return false
        if (System.currentTimeMillis() < St.unlockUntil(this)) return false
        if (!(pkg.contains("settings") || pkg.contains("packageinstaller") || pkg.contains("permissioncontroller"))) return false
        val root = rootInActiveWindow ?: return false
        return try {
            root.findAccessibilityNodeInfosByText(getString(R.string.app_name)).isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    private fun step() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val on = pm.isInteractive && !km.isKeyguardLocked
        if (!on) {
            cur = ""
            Enforcer.tick(this, false)
            return
        }
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()
        if (pkg != null && !ignored(pkg)) cur = pkg
        val fg = Enforcer.controlled(cur)
        Enforcer.tick(this, fg, cur)
        if (fg && !Enforcer.allowed()) kick()
        if (fg && Enforcer.mode == "timed") {
            val r = Enforcer.remaining()
            if (r in 299..300 && !warned5) { warned5 = true; toast(R.string.toast_left5) }
            if (r in 59..60 && !warned1) { warned1 = true; toast(R.string.toast_left1) }
            if (r > 300) { warned5 = false; warned1 = false }
        }
        if (!fg && guardSettings(cur)) goHome(getString(R.string.toast_settings))
    }

    private fun toast(res: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastToast < 2500) return
        lastToast = now
        Toast.makeText(this, res, Toast.LENGTH_LONG).show()
    }

    private fun kick() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastKick < 700) return
        lastKick = now
        performGlobalAction(GLOBAL_ACTION_HOME)
        toast(if (Enforcer.mode == "timed") R.string.toast_timeup else R.string.toast_blocked)
    }

    private fun goHome(msg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastKick < 700) return
        lastKick = now
        performGlobalAction(GLOBAL_ACTION_HOME)
        if (now - lastToast > 2500) {
            lastToast = now
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        h.removeCallbacks(ticker)
        super.onDestroy()
    }
}

class AdminReceiver : DeviceAdminReceiver()

/** Reports "I'm alive / protection state" to the parent every ~15 minutes, even if the service was switched off. */
class HeartbeatReceiver : BroadcastReceiver() {
    companion object {
        fun schedule(c: Context) {
            if (St.role(c) != "child") return
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(c, 3, Intent(c, HeartbeatReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 15 * 60_000L, pi)
        }
    }

    override fun onReceive(c: Context, i: Intent) {
        val pr = goAsync()
        schedule(c)
        Enforcer.load(c)
        Cloud.auth(c, {
            Enforcer.push(c)
            Apps.sync(c)
            Handler(Looper.getMainLooper()).postDelayed({ pr.finish() }, 6000)
        }, { pr.finish() })
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        HeartbeatReceiver.schedule(c)
        WatchService.sync(c)
    }
}
