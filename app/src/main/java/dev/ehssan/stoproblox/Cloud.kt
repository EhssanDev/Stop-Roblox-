package dev.ehssan.stoproblox

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import java.security.MessageDigest
import java.security.SecureRandom

/** Fill these three values from your Firebase project (Project settings → General). See README. */
object Cloud {
    const val API_KEY = "AIzaSyAgs-mV5Cp5er2JCLh2i7A5Lq-auSCpbEw"
    const val APP_ID = "1:98886170207:android:61380c3aaf47bb5b460dea"
    const val PROJECT = "stop-roblox"

    val configured get() = !API_KEY.startsWith("REPLACE")

    fun init(c: Context) {
        if (!configured) return
        if (FirebaseApp.getApps(c).isEmpty()) {
            FirebaseApp.initializeApp(
                c.applicationContext,
                FirebaseOptions.Builder().setApiKey(API_KEY).setApplicationId(APP_ID).setProjectId(PROJECT).build()
            )
        }
    }

    fun db(): FirebaseFirestore = FirebaseFirestore.getInstance()

    /** Anonymous sign-in (once per install); [ok] runs when a user exists. */
    fun auth(c: Context, ok: () -> Unit, fail: (String) -> Unit) {
        if (!configured) {
            fail("not configured")
            return
        }
        try {
            init(c)
            val a = FirebaseAuth.getInstance()
            if (a.currentUser != null) {
                ok()
                return
            }
            a.signInAnonymously().addOnSuccessListener { ok() }.addOnFailureListener { fail(it.message ?: "sign-in failed") }
        } catch (e: Exception) {
            fail(e.message ?: "error")
        }
    }

    fun family(c: Context): DocumentReference = db().collection("families").document(St.fam(c))
    fun kid(c: Context): DocumentReference = family(c).collection("kids").document(St.kid(c))

    private val rng = SecureRandom()
    fun randomId(n: Int): String {
        val chars = "abcdefghijkmnpqrstuvwxyz23456789"
        return (1..n).map { chars[rng.nextInt(chars.length)] }.joinToString("")
    }

    fun randomCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..8).map { chars[rng.nextInt(chars.length)] }.joinToString("")
    }

    fun hashPin(pin: String): String =
        MessageDigest.getInstance("SHA-256").digest(("sr:$pin").toByteArray()).joinToString("") { "%02x".format(it) }
}

object St {
    private fun p(c: Context) = c.getSharedPreferences("sr", Context.MODE_PRIVATE)
    fun role(c: Context) = p(c).getString("role", "") ?: ""
    fun fam(c: Context) = p(c).getString("fam", "") ?: ""
    fun kid(c: Context) = p(c).getString("kid", "") ?: ""
    fun kidName(c: Context) = p(c).getString("kidName", "") ?: ""
    fun pinHash(c: Context) = p(c).getString("pin", "") ?: ""
    fun unlockUntil(c: Context) = p(c).getLong("unlock", 0)

    fun setParent(c: Context, fam: String) = p(c).edit().putString("role", "parent").putString("fam", fam).apply()
    fun setChild(c: Context, fam: String, kid: String, name: String, pinHash: String) =
        p(c).edit().putString("role", "child").putString("fam", fam).putString("kid", kid).putString("kidName", name).putString("pin", pinHash)
            .putString("e_mode", "blocked").putLong("e_grant", 0).putLong("e_used", 0)
            .remove("e_extra").remove("apps_hash").remove("apps_ok").remove("apps_ts").apply()

    fun setPinHash(c: Context, h: String) = p(c).edit().putString("pin", h).apply()
    fun setUnlock(c: Context, until: Long) = p(c).edit().putLong("unlock", until).apply()
    fun lang(c: Context) = p(c).getString("lang", "") ?: ""
    fun clear(c: Context) { val l = lang(c); p(c).edit().clear().putString("lang", l).apply() }
    fun prefs(c: Context) = p(c)
}

object Lang {
    /** Applies the language chosen inside the app (empty = follow the phone). */
    fun wrap(c: Context): Context {
        val code = c.getSharedPreferences("sr", Context.MODE_PRIVATE).getString("lang", "") ?: ""
        if (code.isEmpty()) return c
        val loc = java.util.Locale(code)
        java.util.Locale.setDefault(loc)
        val cfg = android.content.res.Configuration(c.resources.configuration)
        cfg.setLocale(loc)
        cfg.setLayoutDirection(loc)
        return c.createConfigurationContext(cfg)
    }
}
