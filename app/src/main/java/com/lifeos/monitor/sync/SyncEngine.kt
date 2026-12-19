package com.lifeos.monitor.sync

import android.content.Context
import android.os.Build
import com.lifeos.monitor.collect.UsageCollector
import com.lifeos.monitor.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

object SyncEngine {
    private val lock = Mutex()
    private fun nz(v: Long?): Any = v ?: JSONObject.NULL

    /** Collect from UsageStatsManager, then upload anything pending. Safe to call from UI, workers and receivers. */
    suspend fun collectAndUpload(ctx: Context): Boolean = lock.withLock {
        val app = ctx.applicationContext
        try { UsageCollector(app).collect() } catch (e: Exception) { Prefs(app).lastError = "Collection failed: ${e.message}" }
        val ok = upload(app)
        if (!ok || Db.get(app).dao().pending() > 0) Scheduler.uploadWhenOnline(app)
        ok
    }

    suspend fun upload(app: Context): Boolean = withContext(Dispatchers.IO) {
        val prefs = Prefs(app); val dao = Db.get(app).dao()
        if (!prefs.cloudEnabled || !prefs.signedIn) return@withContext true
        val supa = Supa(prefs); val uid = prefs.userId!!; val dev = prefs.deviceId
        try {
            while (true) {
                val apps = dao.dirtyApps(200); val hrs = dao.dirtyHours(400); val scr = dao.dirtyScreen(100)
                if (apps.isEmpty() && hrs.isEmpty() && scr.isEmpty()) break
                supa.upsert("wb_app_daily", "user_id,device_id,day,package", JSONArray().also { a -> apps.forEach {
                    a.put(JSONObject().put("user_id", uid).put("device_id", dev).put("day", it.day).put("package", it.pkg).put("app_name", it.name)
                        .put("event_ms", it.eventMs).put("system_ms", nz(it.systemMs)).put("launches", it.launches)
                        .put("first_ms", nz(it.firstMs)).put("last_ms", nz(it.lastMs)).put("category", it.category ?: JSONObject.NULL)) } })
                supa.upsert("wb_hourly", "user_id,device_id,day,hour", JSONArray().also { a -> hrs.forEach {
                    a.put(JSONObject().put("user_id", uid).put("device_id", dev).put("day", it.day).put("hour", it.hour)
                        .put("fg_ms", it.fgMs).put("screen_ms", nz(it.screenMs))) } })
                supa.upsert("wb_screen_daily", "user_id,device_id,day", JSONArray().also { a -> scr.forEach {
                    a.put(JSONObject().put("user_id", uid).put("device_id", dev).put("day", it.day).put("fg_ms", it.fgMs)
                        .put("interactive_ms", nz(it.interactiveMs)).put("noninteractive_ms", nz(it.nonInteractiveMs))
                        .put("locked_ms", nz(it.lockedMs)).put("system_fg_ms", nz(it.systemFgMs))) } })
                // mark synced only if the row was not modified while uploading (version check) => no lost updates
                apps.forEach { dao.appSynced(it.day, it.pkg, it.version) }
                hrs.forEach { dao.hourSynced(it.day, it.hour, it.version) }
                scr.forEach { dao.screenSynced(it.day, it.version) }
            }
            val now = System.currentTimeMillis()
            supa.upsert("wb_sync_status", "user_id,device_id", JSONArray().put(JSONObject().put("user_id", uid).put("device_id", dev)
                .put("device_name", "${Build.MANUFACTURER} ${Build.MODEL}").put("last_collect_at", prefs.lastCollectAt).put("last_sync_at", now)
                .put("permission_ok", UsageCollector.hasPermission(app)).put("paused", prefs.paused).put("tz", TimeZone.getDefault().id)))
            prefs.lastSyncAt = now; prefs.lastError = null; true
        } catch (e: Exception) { prefs.lastError = e.message ?: "Upload failed"; false }
    }

    suspend fun deleteCloud(app: Context): String? = withContext(Dispatchers.IO) {
        val prefs = Prefs(app)
        try {
            val q = "device_id=eq.${prefs.deviceId}"
            val s = Supa(prefs); listOf("wb_app_daily", "wb_hourly", "wb_screen_daily", "wb_sync_status").forEach { s.delete(it, q) }
            prefs.cloudEnabled = false; null          // re-enabling later re-uploads everything
        } catch (e: Exception) { e.message ?: "Delete failed" }
    }
    suspend fun deleteCloudApp(app: Context, pkg: String) = withContext(Dispatchers.IO) {
        val p = Prefs(app); runCatching { Supa(p).delete("wb_app_daily", "device_id=eq.${p.deviceId}&package=eq.$pkg") }
    }
    suspend fun markAllDirty(app: Context) { val d = Db.get(app).dao(); d.dirtyAllApps(); d.dirtyAllHours(); d.dirtyAllScreens() }
}
