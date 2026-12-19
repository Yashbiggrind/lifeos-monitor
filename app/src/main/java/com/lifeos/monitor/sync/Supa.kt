package com.lifeos.monitor.sync

import com.lifeos.monitor.data.Prefs
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class SupaException(val code: Int, msg: String) : IOException(msg)

/** Minimal Supabase client: email/password auth + PostgREST. Uses the public anon key + the user's JWT (RLS enforced). */
class Supa(private val prefs: Prefs) {
    companion object { private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build(); private val JSON = "application/json".toMediaType() }
    private val base get() = prefs.supaUrl.trimEnd('/')
    private fun req(url: String) = Request.Builder().url(url).header("apikey", prefs.supaKey)

    /** Returns null on success, otherwise an error message. */
    fun signIn(email: String, password: String): String? = try {
        if (base.isBlank() || prefs.supaKey.isBlank()) "Enter the Supabase URL and anon key first"
        else { token("password", JSONObject().put("email", email).put("password", password)); prefs.email = email; null }
    } catch (e: Exception) { e.message ?: "Sign-in failed" }

    private fun token(grant: String, body: JSONObject) {
        val r = http.newCall(req("$base/auth/v1/token?grant_type=$grant").post(body.toString().toRequestBody(JSON)).build()).execute()
        r.use {
            val txt = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw SupaException(it.code, runCatching { JSONObject(txt).optString("error_description", JSONObject(txt).optString("msg", txt)) }.getOrDefault(txt))
            val j = JSONObject(txt)
            prefs.access = j.getString("access_token"); prefs.refresh = j.getString("refresh_token")
            prefs.expiresAt = System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000
            prefs.userId = j.getJSONObject("user").getString("id")
        }
    }
    private fun ensureToken(): String {
        if (!prefs.signedIn) throw SupaException(401, "Not signed in")
        if (System.currentTimeMillis() > prefs.expiresAt - 60_000) refreshNow()
        return prefs.access ?: throw SupaException(401, "Not signed in")
    }
    private fun refreshNow() {
        try { token("refresh_token", JSONObject().put("refresh_token", prefs.refresh)) }
        catch (e: SupaException) { if (e.code in 400..401) prefs.signOut(); throw e }
    }
    private fun call(make: (String) -> Request): String {
        var tok = ensureToken()
        for (attempt in 0..1) {
            http.newCall(make(tok)).execute().use {
                val txt = it.body?.string().orEmpty()
                if (it.code == 401 && attempt == 0) { refreshNow(); tok = prefs.access!! ; return@use }
                if (!it.isSuccessful) throw SupaException(it.code, "Supabase ${it.code}: ${txt.take(200)}")
                return txt
            }
        }
        throw SupaException(401, "Authentication failed")
    }
    fun upsert(table: String, conflict: String, rows: JSONArray) {
        if (rows.length() == 0) return
        call { tok -> req("$base/rest/v1/$table?on_conflict=$conflict").header("Authorization", "Bearer $tok")
            .header("Prefer", "resolution=merge-duplicates,return=minimal").post(rows.toString().toRequestBody(JSON)).build() }
    }
    fun delete(table: String, query: String) {
        call { tok -> req("$base/rest/v1/$table?$query").header("Authorization", "Bearer $tok").delete().build() }
    }
}
