package com.lifeos.monitor.collect

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.lifeos.monitor.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

/** Reads ONLY Android's own UsageStatsManager data (events + aggregates). No private Digital Wellbeing data is touched. */
class UsageCollector(private val ctx: Context) {
    private val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val dao = Db.get(ctx).dao()
    private val prefs = Prefs(ctx)
    private val pm = ctx.packageManager

    companion object {
        const val OVERLAP = 3 * 3600_000L          // re-read the last 3h each time to catch late-arriving events
        const val BACKFILL = 7 * 86_400_000L       // Android keeps ~7-10 days of events
        const val INT = "INTERACTIVE"; const val NON = "NONINTERACTIVE"; const val KG = "KEYGUARD"
        fun hasPermission(ctx: Context): Boolean {
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29)
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            return if (mode == AppOpsManager.MODE_DEFAULT)
                ctx.checkCallingOrSelfPermission("android.permission.PACKAGE_USAGE_STATS") == PackageManager.PERMISSION_GRANTED
            else mode == AppOpsManager.MODE_ALLOWED
        }
    }

    class Walk(val apps: List<AppInterval>, val screens: List<ScreenInterval>,
               val orphanApp: Map<String, Long>, val orphanScreen: Map<String, Long>)
    private class Open(val start: Long) { val cls = HashSet<String>() }

    fun walk(start: Long, end: Long): Walk {
        val ev = usm.queryEvents(start, end); val e = UsageEvents.Event()
        val open = HashMap<String, Open>(); val seen = HashSet<String>()
        val apps = ArrayList<AppInterval>(); val orphanApp = HashMap<String, Long>()
        val sOpen = HashMap<String, Long>(); val sSeen = HashSet<String>()
        val screens = ArrayList<ScreenInterval>(); val orphanS = HashMap<String, Long>()
        fun closeApp(p: String, t: Long) { open.remove(p)?.let { if (t > it.start) apps.add(AppInterval(p, it.start, t)) } }
        fun closeAll(t: Long) { open.keys.toList().forEach { closeApp(it, t) } }
        fun openS(k: String, t: Long) { if (sOpen[k] == null) sOpen[k] = t; sSeen.add(k) }
        fun closeS(k: String, t: Long) {
            val s = sOpen.remove(k)
            if (s != null) { if (t > s) screens.add(ScreenInterval(k, s, t)) } else if (k !in sSeen) orphanS.putIfAbsent(k, t)
        }
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e); val t = e.timeStamp; val p = e.packageName ?: ""
            when (e.eventType) {
                1 -> { val o = open.getOrPut(p) { Open(t) }; o.cls.add(e.className ?: ""); seen.add(p) }   // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
                2, 23 -> {                                                                                   // PAUSED / STOPPED
                    val o = open[p]
                    if (o == null) { if (p !in seen) orphanApp.putIfAbsent(p, t) }
                    else { o.cls.remove(e.className ?: ""); if (o.cls.isEmpty()) closeApp(p, t) }
                }
                15 -> { closeS(NON, t); openS(INT, t) }                    // SCREEN_INTERACTIVE
                16 -> { closeAll(t); closeS(INT, t); openS(NON, t) }       // SCREEN_NON_INTERACTIVE
                17 -> openS(KG, t)                                         // KEYGUARD_SHOWN (API 28+)
                18 -> closeS(KG, t)                                        // KEYGUARD_HIDDEN
                26 -> { closeAll(t); listOf(INT, NON, KG).forEach { closeS(it, t) } }   // DEVICE_SHUTDOWN
            }
        }
        open.forEach { (p, o) -> if (end > o.start) apps.add(AppInterval(p, o.start, end)) }   // provisional, re-read next sync
        sOpen.forEach { (k, s) -> if (end > s) screens.add(ScreenInterval(k, s, end)) }
        return Walk(apps, screens, orphanApp, orphanS)
    }

    /** Incremental collection with an overlapping window. Idempotent: intervals in the window are rebuilt from events. */
    suspend fun collect(): Boolean = withContext(Dispatchers.IO) {
        if (!hasPermission(ctx) || prefs.paused) return@withContext false
        val now = System.currentTimeMillis(); val last = prefs.lastCollectEnd
        var start = if (last <= 0 || now < last || prefs.recompute) now - BACKFILL
        else maxOf(last - OVERLAP, now - BACKFILL)
        if (last > 0 && !prefs.recompute) dao.provisionalStart(last - 2000)?.let { if (it < start && it > now - BACKFILL) start = it }
        val w = walk(start, now)
        dao.delAppFrom(start); dao.delScreenFrom(start)
        dao.putApp(w.apps); dao.putScreen(w.screens)
        w.orphanApp.forEach { (p, t) -> dao.latestApp(p, t)?.let { if (it.endMs < t && it.endMs >= start - 60_000) dao.putApp(listOf(it.copy(endMs = t))) } }
        w.orphanScreen.forEach { (k, t) -> dao.latestScreen(k, t)?.let { if (it.endMs < t && it.endMs >= start - 60_000) dao.putScreen(listOf(it.copy(endMs = t))) } }
        aggregate(start, now)
        prefs.recompute = false; prefs.lastCollectEnd = now; prefs.lastCollectAt = now
        true
    }

    private suspend fun meta(p: String, cache: MutableMap<String, AppMeta>): AppMeta = cache.getOrPut(p) {
        val ai = try { pm.getApplicationInfo(p, 0) } catch (e: Exception) { null }
        val sys = ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
        AppMeta(p, ai?.let { pm.getApplicationLabel(it).toString() } ?: p, sys, excluded = p == ctx.packageName).also { dao.insertMeta(it) }
    }

    private suspend fun aggregate(fromMs: Long, now: Long) {
        val tz = TimeZone.getDefault()
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }
        val metas = dao.metas().associateBy { it.pkg }.toMutableMap()
        val cal = Calendar.getInstance(tz).apply { timeInMillis = fromMs; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        while (cal.timeInMillis <= now) {
            val ds = cal.timeInMillis; val day = f.format(cal.time)
            cal.add(Calendar.DAY_OF_MONTH, 1)
            aggregateDay(day, ds, cal.timeInMillis, now, metas, tz)
        }
    }

    private suspend fun aggregateDay(day: String, ds: Long, de: Long, now: Long, metas: MutableMap<String, AppMeta>, tz: TimeZone) {
        val hide = prefs.hideSystem
        val apps = dao.appBetween(ds, de).groupBy { it.pkg }
        val sys: Map<String, UsageStats> = try { usm.queryAndAggregateUsageStats(ds, minOf(de, now)) } catch (e: Exception) { emptyMap() }
        val sysOk = sys.isNotEmpty()
        val old = dao.appDays(day).associateBy { it.pkg }
        val out = ArrayList<AppDay>(); val all = ArrayList<LongArray>(); var sysSum = 0L
        for (p in apps.keys + sys.keys) {
            val m = meta(p, metas); if (m.excluded || (hide && m.isSystem)) continue
            val sess = Iv.merge((apps[p] ?: emptyList()).map { longArrayOf(it.startMs, it.endMs) }, 3000)   // session = launch
            val clipped = sess.mapNotNull { Iv.clip(it, ds, de) }
            val ev = clipped.sumOf { it[1] - it[0] }
            val sm: Long? = if (sysOk) (sys[p]?.totalTimeInForeground ?: 0L) else null          // Android's own aggregate
            if (ev == 0L && (sm ?: 0L) == 0L) continue
            all.addAll(clipped); sysSum += sm ?: 0L
            val r = AppDay(day, p, m.name, ev, sm, sess.count { it[0] >= ds }, clipped.firstOrNull()?.get(0), clipped.lastOrNull()?.get(1), m.category, now, true)
            val o = old[p]
            out.add(if (o != null && o.name == r.name && o.eventMs == r.eventMs && o.systemMs == r.systemMs && o.launches == r.launches &&
                o.firstMs == r.firstMs && o.lastMs == r.lastMs && o.category == r.category) o else r)
        }
        (old.keys - out.map { it.pkg }.toSet()).forEach { dao.delAppDay(day, it) }
        dao.putAppDays(out)
        val union = Iv.merge(all)
        val scr = dao.screenBetween(ds, de)
        fun kind(k: String): Long? { val l = Iv.merge(scr.filter { it.kind == k }.map { longArrayOf(it.startMs, it.endMs) }); return if (l.isEmpty()) null else Iv.sum(l, ds, de) }
        val interM = Iv.merge(scr.filter { it.kind == INT }.map { longArrayOf(it.startMs, it.endMs) })
        val oldH = dao.hoursOf(day).associateBy { it.hour }; val hrs = ArrayList<HourRow>()
        val c2 = Calendar.getInstance(tz); var hs = ds
        while (hs < de && hs <= now) {
            c2.timeInMillis = hs; val h = c2.get(Calendar.HOUR_OF_DAY); c2.add(Calendar.HOUR_OF_DAY, 1); val he = minOf(c2.timeInMillis, de)
            val fg = Iv.sum(union, hs, he); val sc: Long? = if (interM.isEmpty()) null else Iv.sum(interM, hs, he)
            val o = oldH[h]; hrs.add(if (o != null && o.fgMs == fg && o.screenMs == sc) o else HourRow(day, h, fg, sc, now, true)); hs = he
        }
        dao.putHours(hrs)
        val s = ScreenDay(day, Iv.sum(union, ds, de), kind(INT), kind(NON), kind(KG), if (sysOk) sysSum else null, now, true)
        val o = dao.screenDay(day)
        if (o == null || o.fgMs != s.fgMs || o.interactiveMs != s.interactiveMs || o.nonInteractiveMs != s.nonInteractiveMs || o.lockedMs != s.lockedMs || o.systemFgMs != s.systemFgMs) dao.putScreenDay(s)
    }
}
