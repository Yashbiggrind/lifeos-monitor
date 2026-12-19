package com.lifeos.monitor.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.lifeos.monitor.BuildConfig
import java.util.UUID

class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.applicationContext.getSharedPreferences("lm", Context.MODE_PRIVATE)
    // Tokens live in encrypted storage; falls back to private plain prefs only if the keystore is unusable.
    private val sec: SharedPreferences = try {
        EncryptedSharedPreferences.create(ctx.applicationContext, "lm_secure",
            MasterKey.Builder(ctx.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    } catch (e: Exception) { ctx.applicationContext.getSharedPreferences("lm_secure_fallback", Context.MODE_PRIVATE) }

    private fun b(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun l(k: String) = p.getLong(k, 0L)
    var paused get() = b("paused", false); set(v) = p.edit().putBoolean("paused", v).apply()
    var cloudEnabled get() = b("cloud", true); set(v) = p.edit().putBoolean("cloud", v).apply()
    var hideSystem get() = b("hideSys", true); set(v) = p.edit().putBoolean("hideSys", v).apply()
    var recompute get() = b("recompute", false); set(v) = p.edit().putBoolean("recompute", v).apply()
    var lastCollectEnd get() = l("lce"); set(v) = p.edit().putLong("lce", v).apply()
    var lastCollectAt get() = l("lca"); set(v) = p.edit().putLong("lca", v).apply()
    var lastSyncAt get() = l("lsa"); set(v) = p.edit().putLong("lsa", v).apply()
    var lastError: String? get() = p.getString("err", null); set(v) = p.edit().putString("err", v).apply()
    var supaUrl get() = p.getString("url", "")!!.ifBlank { BuildConfig.SUPABASE_URL }; set(v) = p.edit().putString("url", v.trim()).apply()
    var supaKey get() = p.getString("key", "")!!.ifBlank { BuildConfig.SUPABASE_ANON_KEY }; set(v) = p.edit().putString("key", v.trim()).apply()
    val deviceId: String get() = p.getString("dev", null) ?: UUID.randomUUID().toString().also { p.edit().putString("dev", it).apply() }
    var categories: Set<String>
        get() = p.getStringSet("cats", null) ?: setOf("Study", "Finance", "Trading", "Social Media", "Entertainment", "Communication", "Work", "Games", "Other")
        set(v) = p.edit().putStringSet("cats", v).apply()
    // secure
    var access: String? get() = sec.getString("a", null); set(v) = sec.edit().putString("a", v).apply()
    var refresh: String? get() = sec.getString("r", null); set(v) = sec.edit().putString("r", v).apply()
    var expiresAt: Long get() = sec.getLong("e", 0); set(v) = sec.edit().putLong("e", v).apply()
    var userId: String? get() = sec.getString("u", null); set(v) = sec.edit().putString("u", v).apply()
    var email: String? get() = sec.getString("m", null); set(v) = sec.edit().putString("m", v).apply()
    val signedIn get() = !refresh.isNullOrBlank() && !userId.isNullOrBlank()
    fun signOut() { sec.edit().clear().apply() }
}
