package dev.ehssan.stoproblox

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions

class Kid(
    val id: String, val name: String, val mode: String, val grant: Long, val used: Long, val playing: Boolean,
    val seen: Long, val a11y: Boolean?, val installed: Boolean?, val todaySec: Long, val todayDate: String,
    val extra: List<String> = emptyList(), val app: String = ""
) {
    fun remaining() = (grant - used).coerceAtLeast(0)

    /** Remaining seconds, accounting for play since the child's last report. */
    fun liveRemaining(): Long {
        var r = remaining()
        if (playing && mode == "timed" && seen > 0) r -= ((System.currentTimeMillis() - seen) / 1000).coerceIn(0, 120)
        return r.coerceAtLeast(0)
    }
}

class MainActivity : Activity() {

    override fun attachBaseContext(b: android.content.Context) {
        super.attachBaseContext(Lang.wrap(b))
    }

    private val bg = Color.rgb(14, 17, 23)
    private val panel = Color.rgb(23, 27, 36)
    private val panel2 = Color.rgb(33, 39, 52)
    private val hair = Color.rgb(42, 49, 66)
    private val ink = Color.rgb(243, 245, 249)
    private val sub = Color.rgb(139, 148, 167)
    private val accent = Color.rgb(91, 141, 239)
    private val green = Color.rgb(61, 220, 151)
    private val red = Color.rgb(255, 92, 92)
    private val amber = Color.rgb(255, 176, 32)

    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private var kidsReg: ListenerRegistration? = null
    private var kids: List<Kid> = emptyList()
    private var kidsBox: LinearLayout? = null
    private val live = ArrayList<() -> Unit>()
    private var childRefresh: (() -> Unit)? = null
    private var screen = ""
    private var locked = true
    private var leftAt = 0L
    private var fails = 0
    private var lockUntil = 0L
    private val dialogs = ArrayList<Dialog>()

    private fun track(d: Dialog): Dialog { dialogs.add(d); return d }
    private fun closeDialogs() { for (d in dialogs) try { d.dismiss() } catch (e: Exception) { }; dialogs.clear() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun rounded(c: Int, r: Int, stroke: Int = 0, sc: Int = 0): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(c)
        d.cornerRadius = dp(r).toFloat()
        if (stroke > 0) d.setStroke(dp(stroke), sc)
        return d
    }

    private fun label(t: String, sp: Float, c: Int = ink, weight: String = "sans-serif", spacing: Float = 0f): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = sp
        v.setTextColor(c)
        v.typeface = Typeface.create(weight, Typeface.NORMAL)
        if (spacing != 0f) v.letterSpacing = spacing
        return v
    }

    private fun button(t: String, primary: Boolean, click: () -> Unit): TextView {
        val b = label(t, 15f, if (primary) Color.WHITE else ink, "sans-serif-medium")
        b.gravity = Gravity.CENTER
        b.background = if (primary) rounded(accent, 16) else rounded(panel, 16, 1, hair)
        b.setPadding(dp(16), dp(15), dp(16), dp(15))
        b.setOnClickListener { click() }
        return b
    }

    private fun field(hint: String, numeric: Boolean = false, secret: Boolean = false, max: Int = 0, caps: Boolean = false): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setHintTextColor(sub)
        e.setTextColor(ink)
        e.textSize = 18f
        e.background = rounded(panel2, 14)
        e.setPadding(dp(16), dp(14), dp(16), dp(14))
        e.inputType = when {
            numeric && secret -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            numeric -> InputType.TYPE_CLASS_NUMBER
            caps -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        if (max > 0) e.filters = arrayOf(InputFilter.LengthFilter(max))
        return e
    }

    private fun gap(h: Int) = View(this).also { it.minimumHeight = dp(h) }

    private fun sheet(build: (LinearLayout, Dialog) -> Unit): Dialog {
        val d = Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val sc = ScrollView(this)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(22), dp(12), dp(22), dp(28))
        val bgd = GradientDrawable()
        bgd.setColor(panel)
        val r = dp(28).toFloat()
        bgd.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        sc.background = bgd
        sc.addView(box)
        val handle = View(this)
        handle.background = rounded(hair, 3)
        box.addView(handle, LinearLayout.LayoutParams(dp(40), dp(5)).also { it.gravity = Gravity.CENTER_HORIZONTAL; it.bottomMargin = dp(14) })
        build(box, d)
        d.setContentView(sc)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        track(d).show()
        return d
    }

    // ---------- lifecycle / routing ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Cloud.init(this)
        root = FrameLayout(this)
        root.setBackgroundColor(bg)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            ins
        }
        setContentView(root)
        Enforcer.onUnlinked = { main.post { route() } }
        main.post(object : Runnable {
            override fun run() {
                for (f in live) f()
                childRefresh?.invoke()
                main.postDelayed(this, 1000)
            }
        })
        route()
    }

    override fun onStop() {
        leftAt = System.currentTimeMillis()
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        if (St.role(this) == "parent" && leftAt > 0 && System.currentTimeMillis() - leftAt > 20_000 && !locked) {
            locked = true
            closeDialogs()
            if (screen == "parent") route()
        }
    }

    override fun onResume() {
        super.onResume()
        if (screen == "child") childHome()
    }

    override fun onDestroy() {
        kidsReg?.remove()
        super.onDestroy()
    }

    private fun show(v: View, scroll: Boolean = true) {
        kidsReg?.remove()
        kidsReg = null
        live.clear()
        childRefresh = null
        kidsBox = null
        root.removeAllViews()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(18), dp(20), dp(32))
        col.addView(v, LinearLayout.LayoutParams(-1, -2))
        if (scroll) {
            val sc = ScrollView(this)
            sc.isVerticalScrollBarEnabled = false
            sc.addView(col)
            root.addView(sc, FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels, dp(600)), -1, Gravity.CENTER_HORIZONTAL))
        } else root.addView(col)
    }

    private fun page(build: LinearLayout.() -> Unit): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        l.build()
        return l
    }

    private fun route() {
        screen = ""
        when {
            !Cloud.configured -> notConfigured()
            St.role(this) == "parent" && St.fam(this).isNotEmpty() -> {
                if (St.pinHash(this).isEmpty()) {
                    Cloud.auth(this, {
                        Cloud.family(this).get().addOnSuccessListener { f ->
                            St.setPinHash(this, f.getString("pinHash") ?: "")
                            locked = false
                            parentHome()
                        }.addOnFailureListener { parentHome() }
                    }, { parentHome() })
                } else if (locked) lockScreen() else parentHome()
            }
            St.role(this) == "child" && St.kid(this).isNotEmpty() -> childHome()
            else -> welcome()
        }
    }

    private fun title(t: String, s: String? = null): LinearLayout = page {
        addView(label(t, 26f, ink, "sans-serif-medium"))
        if (s != null) addView(label(s, 14f, sub).also { it.setPadding(0, dp(6), 0, 0) })
    }

    // ---------- onboarding ----------

    private fun notConfigured() {
        show(page {
            addView(title(getString(R.string.app_name)))
            addView(label(getString(R.string.not_configured), 15f, amber).also { it.setPadding(0, dp(20), 0, 0) })
        })
    }

    private fun card(t: String, d: String, click: () -> Unit): View {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.background = rounded(panel, 20, 1, hair)
        c.setPadding(dp(22), dp(22), dp(22), dp(22))
        c.addView(label(t, 19f, ink, "sans-serif-medium"))
        c.addView(label(d, 13f, sub).also { it.setPadding(0, dp(4), 0, 0) })
        c.setOnClickListener { click() }
        return c
    }

    private fun pickLanguage() {
        val names = arrayOf(getString(R.string.lang_system), "English", "العربية", "Deutsch")
        val codes = arrayOf("", "en", "ar", "de")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.language)
            .setItems(names) { _, w ->
                St.prefs(this).edit().putString("lang", codes[w]).apply()
                recreate()
            }.create().also { track(it) }.show()
    }

    private fun langButton(): View {
        val b = label("🌐  " + getString(R.string.language), 13f, sub, "sans-serif-medium")
        b.background = rounded(panel, 14, 1, hair)
        b.setPadding(dp(14), dp(8), dp(14), dp(8))
        b.setOnClickListener { pickLanguage() }
        val w = LinearLayout(this)
        w.gravity = Gravity.END
        w.addView(b)
        return w
    }

    private fun welcome() {
        val logo = android.widget.ImageView(this)
        logo.setImageResource(R.drawable.ic_launcher_foreground)
        logo.background = rounded(Color.rgb(27, 36, 51), 24)
        show(page {
            addView(langButton(), LinearLayout.LayoutParams(-1, -2))
            addView(gap(24))
            addView(logo, LinearLayout.LayoutParams(dp(88), dp(88)))
            addView(gap(18))
            addView(title(getString(R.string.app_name), getString(R.string.welcome_sub)))
            addView(gap(34))
            addView(card(getString(R.string.role_parent), getString(R.string.role_parent_d)) { parentChoice() }, LinearLayout.LayoutParams(-1, -2))
            addView(gap(14))
            addView(card(getString(R.string.role_child), getString(R.string.role_child_d)) { childJoin() }, LinearLayout.LayoutParams(-1, -2))
        })
    }

    private fun parentChoice() {
        show(page {
            addView(title(getString(R.string.role_parent)))
            addView(gap(26))
            addView(card(getString(R.string.setup_parent), getString(R.string.pin_note)) { createFamily() }, LinearLayout.LayoutParams(-1, -2))
            addView(gap(14))
            addView(card(getString(R.string.join_family), getString(R.string.enter_code)) { joinParent() }, LinearLayout.LayoutParams(-1, -2))
            addView(gap(18))
            addView(button(getString(R.string.back), false) { welcome() })
        })
    }

    private fun createFamily() {
        val pin = field(getString(R.string.pin_hint), numeric = true, secret = true, max = 4)
        show(page {
            addView(title(getString(R.string.setup_parent), getString(R.string.pin_note)))
            addView(gap(24))
            addView(pin, LinearLayout.LayoutParams(-1, -2))
            addView(gap(16))
            addView(button(getString(R.string.create), true) {
                val v = pin.text.toString()
                if (v.length != 4) { toast(getString(R.string.err_pin)); return@button }
                Cloud.auth(this@MainActivity, {
                    val id = Cloud.randomId(20)
                    Cloud.db().collection("families").document(id)
                        .set(mapOf("pinHash" to Cloud.hashPin(v), "created" to Timestamp.now()))
                        .addOnSuccessListener { St.setParent(this@MainActivity, id); St.setPinHash(this@MainActivity, Cloud.hashPin(v)); locked = false; route() }
                        .addOnFailureListener { toast(it.message ?: getString(R.string.err_net)) }
                }, { toast(getString(R.string.err_net)) })
            }, LinearLayout.LayoutParams(-1, -2))
            addView(gap(10))
            addView(button(getString(R.string.back), false) { parentChoice() }, LinearLayout.LayoutParams(-1, -2))
        })
    }

    private fun lookupCode(code: String, role: String, ok: (Map<String, Any>) -> Unit) {
        Cloud.auth(this, {
            Cloud.db().collection("codes").document(code.trim().uppercase()).get()
                .addOnSuccessListener { d ->
                    val exp = d.getLong("exp") ?: 0
                    if (!d.exists() || d.getString("role") != role || exp < System.currentTimeMillis()) toast(getString(R.string.err_code))
                    else ok(d.data ?: emptyMap())
                }
                .addOnFailureListener { toast(getString(R.string.err_net)) }
        }, { toast(getString(R.string.err_net)) })
    }

    private fun joinParent() {
        val code = field(getString(R.string.enter_code), max = 8, caps = true)
        show(page {
            addView(title(getString(R.string.join_family)))
            addView(gap(24))
            addView(code, LinearLayout.LayoutParams(-1, -2))
            addView(gap(16))
            addView(button(getString(R.string.join), true) {
                val c = code.text.toString().trim().uppercase()
                lookupCode(c, "parent") { m ->
                    val fam = m["fam"].toString()
                    Cloud.db().collection("families").document(fam).get().addOnSuccessListener { f ->
                        St.setParent(this@MainActivity, fam)
                        St.setPinHash(this@MainActivity, f.getString("pinHash") ?: "")
                        Cloud.db().collection("codes").document(c).delete()
                        locked = false
                        route()
                    }.addOnFailureListener { toast(getString(R.string.err_net)) }
                }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(gap(10))
            addView(button(getString(R.string.back), false) { parentChoice() }, LinearLayout.LayoutParams(-1, -2))
        })
    }

    private fun childJoin() {
        val code = field(getString(R.string.enter_code), max = 8, caps = true)
        show(page {
            addView(title(getString(R.string.child_join_title), getString(R.string.child_join_body)))
            addView(gap(24))
            addView(code, LinearLayout.LayoutParams(-1, -2))
            addView(gap(16))
            addView(button(getString(R.string.join), true) {
                val c = code.text.toString().trim().uppercase()
                lookupCode(c, "child") { m ->
                    val fam = m["fam"].toString()
                    val name = m["name"]?.toString() ?: ""
                    val kid = Cloud.randomId(12)
                    val db = Cloud.db()
                    db.collection("families").document(fam).collection("kids").document(kid)
                        .set(mapOf("name" to name, "mode" to "blocked", "grantTotal" to 0L, "usedTotal" to 0L, "created" to Timestamp.now()))
                        .addOnSuccessListener {
                            db.collection("families").document(fam).get().addOnSuccessListener { f ->
                                St.setChild(this@MainActivity, fam, kid, name, f.getString("pinHash") ?: "")
                                St.setUnlock(this@MainActivity, System.currentTimeMillis() + 15 * 60_000L)
                                db.collection("codes").document(c).delete()
                                Enforcer.start(this@MainActivity)
                                HeartbeatReceiver.schedule(this@MainActivity)
                                route()
                            }.addOnFailureListener { toast(getString(R.string.err_net)) }
                        }
                        .addOnFailureListener { toast(getString(R.string.err_net)) }
                }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(gap(10))
            addView(button(getString(R.string.back), false) { welcome() }, LinearLayout.LayoutParams(-1, -2))
        })
    }

    // ---------- parent ----------

    private fun fmt(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    private fun ago(t: Long): String {
        if (t <= 0) return getString(R.string.never)
        val min = ((System.currentTimeMillis() - t) / 60000).coerceAtLeast(0)
        return when {
            min < 1 -> getString(R.string.ago_now)
            min < 60 -> getString(R.string.ago_min, min.toInt())
            min < 60 * 24 -> getString(R.string.ago_hour, (min / 60).toInt())
            else -> getString(R.string.ago_day, (min / 1440).toInt())
        }
    }

    private fun parentHome() {
        screen = "parent"
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        WatchService.sync(this)
        val body = page {
            val head = LinearLayout(this@MainActivity)
            head.gravity = Gravity.CENTER_VERTICAL
            head.addView(label(getString(R.string.app_name), 24f, ink, "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
            val gear = label("⚙", 22f, sub)
            gear.setPadding(dp(12), dp(4), dp(4), dp(4))
            gear.setOnClickListener { parentSettings() }
            head.addView(gear)
            addView(head)
            addView(gap(18))
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        body.addView(box)
        body.addView(gap(8))
        body.addView(button(getString(R.string.add_child), true) { addChild() })
        show(body)
        kidsBox = box
        renderKids()
        Cloud.auth(this, {
            kidsReg = Cloud.family(this).collection("kids").addSnapshotListener { s, _ ->
                if (s == null) return@addSnapshotListener
                kids = s.documents.map { d ->
                    Kid(
                        d.id, d.getString("name") ?: "", d.getString("mode") ?: "blocked", d.getLong("grantTotal") ?: 0, d.getLong("usedTotal") ?: 0,
                        d.getBoolean("playingNow") ?: false, d.getTimestamp("lastSeen")?.toDate()?.time ?: 0,
                        d.getBoolean("a11yOn"), d.getBoolean("robloxInstalled"), d.getLong("todaySec") ?: 0, d.getString("todayDate") ?: "",
                        (d.get("blockedPkgs") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(), d.getString("playingApp") ?: ""
                    )
                }.sortedBy { it.name.lowercase() }
                renderKids()
            }
        }, { toast(getString(R.string.err_net)) })
    }

    private fun kidDoc(id: String) = Cloud.family(this).collection("kids").document(id)

    private fun setMode(k: Kid, mode: String) {
        kidDoc(k.id).set(mapOf("mode" to mode), SetOptions.merge())
    }

    private fun renderKids() {
        val box = kidsBox ?: return
        live.clear()
        box.removeAllViews()
        if (kids.isEmpty()) {
            val e = LinearLayout(this)
            e.orientation = LinearLayout.VERTICAL
            e.background = rounded(panel, 18, 1, hair)
            e.setPadding(dp(20), dp(22), dp(20), dp(22))
            e.addView(label(getString(R.string.no_kids), 17f, ink, "sans-serif-medium"))
            e.addView(label(getString(R.string.no_kids_d), 13f, sub).also { it.setPadding(0, dp(6), 0, 0) })
            box.addView(e)
        }
        val today = java.time.LocalDate.now().toString()
        for (k in kids) {
            val c = LinearLayout(this)
            c.orientation = LinearLayout.VERTICAL
            c.background = rounded(panel, 20, 1, hair)
            c.setPadding(dp(18), dp(16), dp(18), dp(16))

            val top = LinearLayout(this)
            top.gravity = Gravity.CENTER_VERTICAL
            val nm = label(k.name, 19f, ink, "sans-serif-medium")
            nm.setOnClickListener { kidMenu(k) }
            top.addView(nm, LinearLayout.LayoutParams(0, -2, 1f))
            val pill = label("", 12f, Color.BLACK, "sans-serif-medium", 0.08f)
            pill.setPadding(dp(12), dp(5), dp(12), dp(5))
            top.addView(pill)
            c.addView(top)

            val info = label("", 12.5f, sub)
            info.setPadding(0, dp(6), 0, 0)
            c.addView(info)
            val warn = label("", 12.5f, red)
            warn.setPadding(0, dp(4), 0, 0)
            c.addView(warn)

            fun refresh() {
                val rem = k.liveRemaining()
                val (txt, col) = when {
                    k.mode == "allowed" -> getString(R.string.pill_allowed) to green
                    k.mode == "timed" && rem > 0 -> fmt(rem) to amber
                    k.mode == "timed" -> getString(R.string.pill_timeup) to red
                    else -> getString(R.string.pill_blocked) to red
                }
                pill.text = txt
                pill.background = rounded(col, 12)
                val fresh = k.seen > 0 && System.currentTimeMillis() - k.seen < 120_000
                val parts = ArrayList<String>()
                parts.add(if (k.playing && fresh) (if (k.app.isNotEmpty()) getString(R.string.using_now, k.app) else getString(R.string.playing_now)) else getString(R.string.last_seen, ago(k.seen)))
                if (k.todayDate == today) parts.add(getString(R.string.today_play, (k.todaySec / 60).toInt()))
                info.text = parts.joinToString("  ·  ")
                info.setTextColor(if (k.playing && fresh) green else sub)
                val stale = k.seen > 0 && System.currentTimeMillis() - k.seen > 45 * 60_000L
                warn.text = when {
                    k.a11y == false || (stale && k.seen > 0) -> "⚠ " + getString(R.string.warn_protection)
                    k.installed == false -> getString(R.string.warn_no_roblox)
                    else -> ""
                }
                warn.setTextColor(if (k.installed == false && k.a11y != false && !stale) sub else red)
                warn.visibility = if (warn.text.isEmpty()) View.GONE else View.VISIBLE
            }
            refresh()
            live.add { refresh() }

            val seg = LinearLayout(this)
            seg.background = rounded(bg, 14)
            seg.setPadding(dp(3), dp(3), dp(3), dp(3))
            fun segBtn(t: String, on: Boolean, click: () -> Unit) {
                val b = label(t, 14f, if (on) Color.WHITE else sub, "sans-serif-medium")
                b.gravity = Gravity.CENTER
                b.setPadding(0, dp(11), 0, dp(11))
                if (on) b.background = rounded(accent, 11)
                b.setOnClickListener { click() }
                seg.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
            }
            segBtn(getString(R.string.mode_blocked), k.mode == "blocked") { setMode(k, "blocked") }
            segBtn(getString(R.string.mode_allowed), k.mode == "allowed") { setMode(k, "allowed") }
            segBtn(getString(R.string.mode_timer), k.mode == "timed") { timerSheet(k) }
            c.addView(seg, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(14) })

            val appsRow = label(getString(R.string.apps_row, 1 + k.extra.size) + "  ›", 13.5f, ink, "sans-serif-medium")
            appsRow.gravity = Gravity.CENTER
            appsRow.background = rounded(panel2, 12)
            appsRow.setPadding(0, dp(11), 0, dp(11))
            appsRow.setOnClickListener { appsSheet(k) }
            c.addView(appsRow, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(10) })

            if (k.mode == "timed") {
                val row = LinearLayout(this)
                for (m in listOf(15, 30, 60)) {
                    val b = label(getString(R.string.plus_min, m), 13f, ink, "sans-serif-medium")
                    b.gravity = Gravity.CENTER
                    b.background = rounded(panel2, 12)
                    b.setPadding(0, dp(10), 0, dp(10))
                    b.setOnClickListener { setTimer(k, m, true) }
                    row.addView(b, LinearLayout.LayoutParams(0, -2, 1f).also { it.marginEnd = dp(8) })
                }
                c.addView(row, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(10) })
            }
            box.addView(c, LinearLayout.LayoutParams(-1, -2).also { it.bottomMargin = dp(12) })
        }
    }

    private fun setTimer(k: Kid, minutes: Int, add: Boolean) {
        val grant: Any = if (add && k.mode == "timed" && k.remaining() > 0) FieldValue.increment(minutes * 60L) else k.used + minutes * 60L
        kidDoc(k.id).set(mapOf("mode" to "timed", "grantTotal" to grant), SetOptions.merge())
    }

    private fun timerSheet(k: Kid) {
        sheet { box, d ->
            box.addView(label(getString(R.string.timer_title, k.name), 21f, ink, "sans-serif-medium"))
            box.addView(label(getString(R.string.timer_set), 12f, accent, "sans-serif-medium", 0.15f).also { it.setPadding(0, dp(20), 0, dp(10)) })
            fun chips(list: List<Int>, add: Boolean) {
                var row: LinearLayout? = null
                for ((i, m) in list.withIndex()) {
                    if (i % 3 == 0) {
                        row = LinearLayout(this)
                        box.addView(row, LinearLayout.LayoutParams(-1, -2).also { it.bottomMargin = dp(8) })
                    }
                    val b = label(if (add) getString(R.string.plus_min, m) else getString(R.string.min_fmt, m), 15f, ink, "sans-serif-medium")
                    b.gravity = Gravity.CENTER
                    b.background = rounded(panel2, 14)
                    b.setPadding(0, dp(14), 0, dp(14))
                    b.setOnClickListener { setTimer(k, m, add); d.dismiss() }
                    row!!.addView(b, LinearLayout.LayoutParams(0, -2, 1f).also { it.marginEnd = dp(8) })
                }
            }
            chips(listOf(15, 30, 45, 60, 90, 120), false)
            if (k.mode == "timed" && k.remaining() > 0) {
                box.addView(label(getString(R.string.timer_add), 12f, accent, "sans-serif-medium", 0.15f).also { it.setPadding(0, dp(14), 0, dp(10)) })
                chips(listOf(10, 15, 30), true)
            }
            val custom = field(getString(R.string.custom_min), numeric = true, max = 4)
            box.addView(custom, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(8) })
            box.addView(button(getString(R.string.start), true) {
                val m = custom.text.toString().toIntOrNull() ?: 0
                if (m > 0) { setTimer(k, m, false); d.dismiss() }
            }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(10) })
        }
    }

    private fun appsSheet(k: Kid) {
        val sel = HashSet(k.extra)
        sheet { box, d ->
            box.addView(label(getString(R.string.apps_title, k.name), 21f, ink, "sans-serif-medium"))
            box.addView(label(getString(R.string.apps_note), 13f, sub).also { it.setPadding(0, dp(6), 0, dp(12)) })
            val q = field(getString(R.string.apps_search))
            box.addView(q, LinearLayout.LayoutParams(-1, -2))
            val listBox = LinearLayout(this)
            listBox.orientation = LinearLayout.VERTICAL
            box.addView(listBox, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(10) })
            var all: List<Pair<String, String>>? = null

            fun row(name: String, pkg: String?, fixed: Boolean) {
                val r = LinearLayout(this)
                r.gravity = Gravity.CENTER_VERTICAL
                r.background = rounded(panel2, 14)
                r.setPadding(dp(14), dp(12), dp(14), dp(12))
                val tx = LinearLayout(this)
                tx.orientation = LinearLayout.VERTICAL
                tx.addView(label(name, 15f, ink, "sans-serif-medium"))
                tx.addView(label(if (fixed) getString(R.string.apps_always) else pkg ?: "", 11f, sub))
                r.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
                val ck = label("", 16f, Color.WHITE, "sans-serif-medium")
                ck.gravity = Gravity.CENTER
                fun paint() {
                    val on = fixed || (pkg != null && sel.contains(pkg))
                    ck.text = if (on) "✓" else ""
                    ck.background = if (on) rounded(if (fixed) hair else accent, 8) else rounded(bg, 8, 1, hair)
                }
                paint()
                r.addView(ck, LinearLayout.LayoutParams(dp(28), dp(28)))
                if (!fixed && pkg != null) r.setOnClickListener {
                    if (!sel.add(pkg)) sel.remove(pkg)
                    paint()
                    kidDoc(k.id).set(mapOf("blockedPkgs" to sel.toList()), SetOptions.merge())
                }
                listBox.addView(r, LinearLayout.LayoutParams(-1, -2).also { it.bottomMargin = dp(8) })
            }

            fun render() {
                listBox.removeAllViews()
                val a = all
                if (a == null) {
                    listBox.addView(label(getString(R.string.apps_loading), 13f, sub))
                    return
                }
                val f = q.text.toString().trim().lowercase()
                row("Roblox", null, true)
                val shown = a.filter { f.isEmpty() || it.second.lowercase().contains(f) || it.first.lowercase().contains(f) }
                if (shown.isEmpty()) listBox.addView(label(getString(R.string.apps_empty), 13f, sub))
                for ((pkg, name) in shown) row(name, pkg, false)
            }
            render()
            kidDoc(k.id).collection("meta").document("apps").get().addOnSuccessListener { s ->
                val l = (s.get("list") as? List<*>)?.mapNotNull { it as? String }
                if (l != null) {
                    all = l.map { val i = it.indexOf('|'); if (i > 0) it.substring(0, i) to it.substring(i + 1) else it to it }
                    render()
                }
            }.addOnFailureListener { toast(getString(R.string.err_net)) }
            q.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) { render() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
    }

    private fun kidMenu(k: Kid) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(k.name)
            .setItems(arrayOf(getString(R.string.menu_rename), getString(R.string.menu_remove))) { _, w ->
                if (w == 0) {
                    val f = field(getString(R.string.child_name))
                    f.setText(k.name)
                    sheet { box, d ->
                        box.addView(label(getString(R.string.menu_rename), 21f, ink, "sans-serif-medium"))
                        box.addView(f, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(14) })
                        box.addView(button(getString(R.string.save), true) {
                            val n = f.text.toString().trim()
                            if (n.isNotEmpty()) { kidDoc(k.id).set(mapOf("name" to n), SetOptions.merge()); d.dismiss() }
                        }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(12) })
                    }
                } else {
                    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setMessage(getString(R.string.remove_confirm, k.name))
                        .setPositiveButton(R.string.menu_remove) { _, _ -> kidDoc(k.id).delete() }
                        .setNegativeButton(R.string.cancel, null).create().also { track(it) }.show()
                }
            }.create().also { track(it) }.show()
    }

    private fun showCode(title: String, body: String, role: String, name: String) {
        val code = Cloud.randomCode()
        Cloud.db().collection("codes").document(code)
            .set(mapOf("fam" to St.fam(this), "role" to role, "name" to name, "exp" to System.currentTimeMillis() + 30 * 60_000L))
            .addOnFailureListener { toast(getString(R.string.err_net)) }
        sheet { box, d ->
            box.addView(label(title, 21f, ink, "sans-serif-medium"))
            val c = label(code.substring(0, 4) + " " + code.substring(4), 36f, ink, "sans-serif-medium", 0.1f)
            c.gravity = Gravity.CENTER
            c.background = rounded(panel2, 18)
            c.setPadding(0, dp(22), 0, dp(22))
            box.addView(c, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(16) })
            box.addView(label(body, 13f, sub).also { it.setPadding(0, dp(14), 0, dp(14)) })
            box.addView(button(getString(R.string.ok), true) { d.dismiss() }, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun addChild() {
        val f = field(getString(R.string.child_name))
        sheet { box, d ->
            box.addView(label(getString(R.string.add_child).trimStart('＋', ' '), 21f, ink, "sans-serif-medium"))
            box.addView(f, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(14) })
            box.addView(button(getString(R.string.create), true) {
                val n = f.text.toString().trim()
                if (n.isEmpty()) { toast(getString(R.string.err_name)); return@button }
                d.dismiss()
                showCode(getString(R.string.code_title, n), getString(R.string.code_body), "child", n)
            }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(12) })
        }
    }

    private fun lockScreen() {
        screen = "lock"
        val pin = field(getString(R.string.lock_title), numeric = true, secret = true, max = 4)
        pin.gravity = Gravity.CENTER
        pin.textSize = 28f
        val msg = label("", 13f, red)
        msg.gravity = Gravity.CENTER
        show(page {
            addView(gap(90))
            addView(label("🔒", 40f).also { it.gravity = Gravity.CENTER })
            addView(label(getString(R.string.lock_title), 24f, ink, "sans-serif-medium").also { it.gravity = Gravity.CENTER; it.setPadding(0, dp(10), 0, dp(4)) })
            addView(label(getString(R.string.lock_sub), 14f, sub).also { it.gravity = Gravity.CENTER })
            addView(gap(26))
            addView(pin, LinearLayout.LayoutParams(-1, -2))
            addView(gap(12))
            addView(msg, LinearLayout.LayoutParams(-1, -2))
        })
        pin.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) {
                val v = e?.toString() ?: return
                if (v.length < 4) return
                val now = System.currentTimeMillis()
                if (now < lockUntil) {
                    msg.text = getString(R.string.lock_wait, ((lockUntil - now) / 1000 + 1).toInt())
                    pin.setText("")
                    return
                }
                if (Cloud.hashPin(v) == St.pinHash(this@MainActivity)) {
                    fails = 0
                    locked = false
                    route()
                } else {
                    fails++
                    if (fails >= 5) { lockUntil = now + 60_000L; fails = 0 }
                    msg.text = getString(R.string.wrong_pin)
                    pin.setText("")
                }
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        pin.requestFocus()
    }

    private fun switchRow(t: String, d: String, on: Boolean, ch: (Boolean) -> Unit): View {
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(12), 0, dp(12))
        val tx = LinearLayout(this)
        tx.orientation = LinearLayout.VERTICAL
        tx.addView(label(t, 15f, ink, "sans-serif-medium"))
        tx.addView(label(d, 12f, sub).also { it.setPadding(0, dp(2), dp(12), 0) })
        row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        val s = android.widget.Switch(this)
        s.isChecked = on
        s.thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.WHITE, Color.rgb(170, 175, 190)))
        s.trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(accent, panel2))
        s.setOnCheckedChangeListener { _, v -> ch(v) }
        row.addView(s)
        return row
    }

    private fun parentSettings() {
        sheet { box, d ->
            box.addView(label(getString(R.string.parent_settings), 21f, ink, "sans-serif-medium"))
            box.addView(button("🌐  " + getString(R.string.language), false) { d.dismiss(); pickLanguage() }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(16) })
            box.addView(switchRow(getString(R.string.set_alerts), getString(R.string.set_alerts_d), WatchService.alertsOn(this)) {
                WatchService.setAlerts(this, it)
                WatchService.sync(this)
            }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(10) })
            box.addView(button(getString(R.string.set_battery), false) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                }
            }, LinearLayout.LayoutParams(-1, -2).also { it.bottomMargin = dp(10) })
            box.addView(button(getString(R.string.add_parent_phone), false) {
                d.dismiss()
                showCode(getString(R.string.add_parent_phone), getString(R.string.code_parent_body), "parent", "")
            }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(16) })
            box.addView(button(getString(R.string.leave_family), false) {
                d.dismiss()
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setMessage(R.string.leave_confirm)
                    .setPositiveButton(R.string.ok) { _, _ -> St.clear(this); route() }
                    .setNegativeButton(R.string.cancel, null).create().also { track(it) }.show()
            }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(10) })
        }
    }

    // ---------- child ----------

    private fun batteryOk() = (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun childHome() {
        screen = "child"
        Enforcer.load(this)
        Enforcer.start(this)
        val status = label("", 26f, ink, "sans-serif-medium")
        val sub1 = label("", 13f, sub)
        val steps = LinearLayout(this)
        steps.orientation = LinearLayout.VERTICAL
        val body = page {
            addView(label(getString(R.string.linked_as, St.kidName(this@MainActivity)), 13f, sub))
            addView(gap(14))
            val c = LinearLayout(this@MainActivity)
            c.orientation = LinearLayout.VERTICAL
            c.background = rounded(panel, 22, 1, hair)
            c.setPadding(dp(22), dp(26), dp(22), dp(26))
            c.addView(status)
            c.addView(sub1.also { it.setPadding(0, dp(6), 0, 0) })
            addView(c, LinearLayout.LayoutParams(-1, -2))
            addView(gap(22))
            addView(steps)
            addView(gap(18))
            addView(button(getString(R.string.parent_options), false) { parentOptions() })
            addView(gap(10))
            addView(langButton())
        }
        show(body)
        fun refresh() {
            when (Enforcer.mode) {
                "allowed" -> { status.text = getString(R.string.status_allowed); status.setTextColor(green) }
                "timed" -> if (Enforcer.remaining() > 0) { status.text = getString(R.string.status_timed, fmt(Enforcer.remaining())); status.setTextColor(amber) }
                else { status.text = getString(R.string.status_timeup); status.setTextColor(red) }
                else -> { status.text = getString(R.string.status_blocked); status.setTextColor(red) }
            }
            sub1.text = if (Enforcer.playing) getString(R.string.playing_now) else ""
        }
        fun buildSteps() {
            steps.removeAllViews()
            val a = Enforcer.a11yEnabled(this)
            val ad = Enforcer.adminActive(this)
            val b = batteryOk()
            if (a && ad && b) return
            steps.addView(label(getString(R.string.setup_steps).uppercase(), 11f, accent, "sans-serif-medium", 0.18f).also { it.setPadding(0, 0, 0, dp(10)) })
            fun step(t: String, d: String, done: Boolean, act: () -> Unit) {
                val r = LinearLayout(this)
                r.gravity = Gravity.CENTER_VERTICAL
                r.background = rounded(panel, 16, 1, hair)
                r.setPadding(dp(16), dp(14), dp(14), dp(14))
                val tx = LinearLayout(this)
                tx.orientation = LinearLayout.VERTICAL
                tx.addView(label(t, 15f, ink, "sans-serif-medium"))
                tx.addView(label(d, 12f, sub).also { it.setPadding(0, dp(2), dp(8), 0) })
                r.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
                val b2 = label(if (done) "✓ " + getString(R.string.btn_done) else getString(R.string.btn_setup), 13f, if (done) green else Color.WHITE, "sans-serif-medium")
                b2.setPadding(dp(14), dp(9), dp(14), dp(9))
                if (!done) { b2.background = rounded(accent, 12); b2.setOnClickListener { act() } }
                r.addView(b2)
                steps.addView(r, LinearLayout.LayoutParams(-1, -2).also { it.bottomMargin = dp(8) })
            }
            step(getString(R.string.step_a11y), getString(R.string.step_a11y_d), a) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            if (!a) steps.addView(label(getString(R.string.restricted_hint), 12f, amber).also { it.setPadding(dp(4), 0, dp(4), dp(10)) })
            step(getString(R.string.step_admin), getString(R.string.step_admin_d), ad) {
                startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this, AdminReceiver::class.java))
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_explain)))
            }
            step(getString(R.string.step_battery), getString(R.string.step_battery_d), b) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                }
            }
        }
        var lastSig = ""
        childRefresh = {
            refresh()
            val sig = "${Enforcer.a11yEnabled(this)}${Enforcer.adminActive(this)}${batteryOk()}"
            if (sig != lastSig) { lastSig = sig; buildSteps() }
        }
        refresh()
    }

    private fun parentOptions() {
        val pin = field(getString(R.string.pin_prompt), numeric = true, secret = true, max = 4)
        sheet { box, d ->
            box.addView(label(getString(R.string.parent_options), 21f, ink, "sans-serif-medium"))
            box.addView(pin, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(14) })
            val actions = LinearLayout(this)
            actions.orientation = LinearLayout.VERTICAL
            box.addView(actions, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(12) })
            lateinit var okBtn: View
            okBtn = button(getString(R.string.ok), true) {
                if (St.pinHash(this).isNotEmpty() && Cloud.hashPin(pin.text.toString()) == St.pinHash(this)) {
                    pin.visibility = View.GONE
                    okBtn.visibility = View.GONE
                    actions.addView(button(getString(R.string.unlock_settings), false) {
                        St.setUnlock(this, System.currentTimeMillis() + 5 * 60_000L)
                        d.dismiss()
                    }, LinearLayout.LayoutParams(-1, -2).also { p -> p.bottomMargin = dp(10) })
                    actions.addView(button(getString(R.string.unlink), false) {
                        d.dismiss()
                        try { Cloud.kid(this).delete() } catch (e: Exception) { }
                        St.clear(this)
                        Enforcer.mode = "allowed"
                        route()
                    }, LinearLayout.LayoutParams(-1, -2))
                } else toast(getString(R.string.wrong_pin))
            }
            box.addView(okBtn, LinearLayout.LayoutParams(-1, -2))
        }
    }
}
