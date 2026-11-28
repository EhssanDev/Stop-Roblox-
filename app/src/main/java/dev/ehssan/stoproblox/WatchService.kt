package dev.ehssan.stoproblox

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions

/** Parent phone: watches the children's status and alerts when one starts playing while Roblox is Allowed. */
class WatchService : Service() {
    companion object {
        const val CH_WATCH = "watch"
        const val CH_ALERT = "play_alerts"

        fun alertsOn(c: Context) = St.prefs(c).getBoolean("alerts", true)
        fun setAlerts(c: Context, v: Boolean) = St.prefs(c).edit().putBoolean("alerts", v).apply()

        fun sync(c: Context) {
            try {
                if (St.role(c) == "parent" && St.fam(c).isNotEmpty() && alertsOn(c)) c.startForegroundService(Intent(c, WatchService::class.java))
                else c.stopService(Intent(c, WatchService::class.java))
            } catch (e: Exception) {
            }
        }
    }

    override fun attachBaseContext(b: android.content.Context) {
        super.attachBaseContext(Lang.wrap(b))
    }

    private var reg: ListenerRegistration? = null
    private val playing = HashMap<String, Boolean>()
    private val lastAlert = HashMap<String, Long>()
    private var first = true

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_WATCH, "Watching", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Play alerts", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH_WATCH)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.watch_title))
            .setContentText(getString(R.string.watch_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(2, n)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (St.role(this) != "parent" || St.fam(this).isEmpty() || !alertsOn(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (reg == null) {
            Cloud.auth(this, {
                reg = Cloud.family(this).collection("kids").addSnapshotListener { s, _ ->
                    if (s == null) return@addSnapshotListener
                    val now = System.currentTimeMillis()
                    for (d in s.documents) {
                        val seen = d.getTimestamp("lastSeen")?.toDate()?.time ?: 0L
                        val fresh = d.getTimestamp("lastSeen") == null || now - seen < 180_000
                        val isPlaying = (d.getBoolean("playingNow") ?: false) && fresh
                        val was = playing[d.id]
                        playing[d.id] = isPlaying
                        if (isPlaying && d.getString("mode") == "allowed") {
                            val last = lastAlert[d.id] ?: 0L
                            if (was != true && !first) alert(d.id, d.getString("name") ?: "", d.getString("playingApp") ?: "", false)
                            else if (now - last > 45 * 60_000L && (was == true || first)) alert(d.id, d.getString("name") ?: "", d.getString("playingApp") ?: "", true)
                        }
                    }
                    first = false
                }
            }, { })
        }
        return START_STICKY
    }

    private fun alert(kidId: String, name: String, app: String, more: Boolean) {
        lastAlert[kidId] = System.currentTimeMillis()
        val nid = 1000 + (kidId.hashCode() and 0xFFFF)
        fun act(a: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
            this, nid + code, Intent(this, NotifActionReceiver::class.java).setAction(a).putExtra("kid", kidId).putExtra("nid", nid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(this, nid, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.alert_title, name, if (app.isEmpty()) "Roblox" else app))
            .setContentText(getString(if (more) R.string.alert_more else R.string.alert_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.act_block), act("block", 1)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.act_15), act("t15", 2)).build())
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(nid, n)
        } catch (e: Exception) {
        }
    }

    override fun onDestroy() {
        reg?.remove()
        reg = null
        super.onDestroy()
    }
}

/** Handles the "Block now" / "15 min" buttons on the alert notification. */
class NotifActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val kid = i.getStringExtra("kid") ?: return
        val nid = i.getIntExtra("nid", 0)
        val pr = goAsync()
        Cloud.auth(c, {
            val doc = Cloud.family(c).collection("kids").document(kid)
            if (i.action == "block") {
                doc.set(mapOf("mode" to "blocked"), SetOptions.merge()).addOnCompleteListener { pr.finish() }
            } else {
                doc.get().addOnSuccessListener { d ->
                    val used = d.getLong("usedTotal") ?: 0L
                    doc.set(mapOf("mode" to "timed", "grantTotal" to used + 15 * 60L), SetOptions.merge()).addOnCompleteListener { pr.finish() }
                }.addOnFailureListener { pr.finish() }
            }
            c.getSystemService(NotificationManager::class.java).cancel(nid)
        }, { pr.finish() })
    }
}
