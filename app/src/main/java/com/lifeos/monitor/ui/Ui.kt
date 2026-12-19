package com.lifeos.monitor.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.lifeos.monitor.collect.UsageCollector
import com.lifeos.monitor.data.*
import com.lifeos.monitor.sync.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

fun dayStr(offset: Int = 0): String { val c = Calendar.getInstance(); c.add(Calendar.DAY_OF_MONTH, offset); return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time) }
fun dur(ms: Long?): String = if (ms == null) "Unavailable" else { val m = ms / 60000; if (m >= 60) "${m / 60}h ${"%02d".format(m % 60)}m" else if (m > 0) "${m}m" else "${ms / 1000}s" }
fun ts(ms: Long): String = if (ms <= 0) "Never" else SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

data class Snap(val status: String, val detail: String, val perm: Boolean, val online: Boolean, val battery: Boolean,
                val lastCollect: Long, val lastSync: Long, val err: String?, val pending: Int)

fun snapshot(ctx: Context, pending: Int): Snap {
    val p = Prefs(ctx); val perm = UsageCollector.hasPermission(ctx)
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val online = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    val pw = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val battery = !pw.isIgnoringBatteryOptimizations(ctx.packageName) || (Build.VERSION.SDK_INT >= 28 && am.isBackgroundRestricted)
    val (s, d) = when {
        !perm -> "Permission required" to "Grant Usage access so Android's usage statistics can be read."
        p.paused -> "Paused" to "Monitoring is paused by you."
        p.lastError != null -> "Last sync failed" to p.lastError!!
        p.lastCollectAt == 0L -> "Data unavailable" to "No collection has completed yet."
        !online && pending > 0 -> "Offline" to "$pending records are stored locally and will upload when the network returns."
        battery -> "Battery restriction detected" to "Android may delay background collection. Data is still read back to the last 7 days when it runs."
        pending > 0 && p.cloudEnabled && p.signedIn -> "Synchronisation pending" to "$pending records waiting to upload."
        else -> "Active" to "Collecting from Android UsageStatsManager."
    }
    return Snap(s, d, perm, online, battery, p.lastCollectAt, p.lastSyncAt, p.lastError, pending)
}

@Composable fun Bars(values: List<Float>, modifier: Modifier = Modifier.fillMaxWidth().height(110.dp)) {
    val c = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val mx = (values.maxOrNull() ?: 0f).takeIf { it > 0f } ?: 1f; val bw = size.width / values.size.coerceAtLeast(1)
        values.forEachIndexed { i, v -> val h = size.height * v / mx; drawRect(c, Offset(i * bw + bw * .15f, size.height - h), Size(bw * .7f, h)) }
    }
}
@Composable fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { Column(Modifier.padding(14.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp)); content() } }
}

@Composable fun MonitorApp(perm: Boolean, onExport: () -> Unit) {
    val ctx = LocalContext.current
    if (!perm) { Onboarding(); return }
    var tab by remember { mutableStateOf(0) }
    Scaffold(bottomBar = { NavigationBar { listOf("Today", "Apps", "Status", "Settings").forEachIndexed { i, t ->
        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text("•") }, label = { Text(t) }) } } }) { pad ->
        Column(Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState())) {
            when (tab) { 0 -> Today(ctx); 1 -> Apps(ctx); 2 -> StatusTab(ctx); else -> SettingsTab(ctx, onExport) }
        }
    }
}

@Composable fun Onboarding() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("LIFEOS Monitor", style = MaterialTheme.typography.headlineMedium); Spacer(Modifier.height(12.dp))
        Text("Your phone already records app usage. LIFEOS Monitor reads those existing statistics through Android's official UsageStatsManager and sends daily and hourly totals to your own LIFEOS account.")
        Spacer(Modifier.height(8.dp))
        Text("It needs the Usage access permission. It never reads messages, passwords, keyboard input, screen contents, browser pages, camera or microphone, and it does not use accessibility services.")
        Spacer(Modifier.height(16.dp))
        Button(onClick = {
            val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (e: Exception) { }
        }) { Text("Open Usage access settings") }
        Spacer(Modifier.height(8.dp)); Text("Find LIFEOS Monitor in the list, turn on 'Allow usage access', then come back.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable fun Today(ctx: Context) {
    val dao = remember { Db.get(ctx).dao() }
    val day by produceState(dayStr()) { while (true) { value = dayStr(); delay(60_000) } }
    val sd by dao.screenDayFlow(day).collectAsState(null)
    val hours by dao.hoursFlow(day).collectAsState(emptyList())
    val apps by dao.appDaysFlow(day).collectAsState(emptyList())
    val week by dao.screenRange(dayStr(-6), day).collectAsState(emptyList())
    Text(day, style = MaterialTheme.typography.titleLarge)
    Section("Today") {
        Text("App foreground time: ${dur(sd?.fgMs)}"); Text("Screen interactive: ${dur(sd?.interactiveMs)}")
        Text("Screen non-interactive: ${dur(sd?.nonInteractiveMs)}"); Text("Keyguard (locked) shown: ${dur(sd?.lockedMs)}")
        Text("Android's own app total: ${dur(sd?.systemFgMs)}", style = MaterialTheme.typography.bodySmall)
    }
    Section("Hourly usage") { val m = hours.associateBy { it.hour }; Bars((0..23).map { (m[it]?.fgMs ?: 0L).toFloat() }); Text("00:00 → 23:00", style = MaterialTheme.typography.bodySmall) }
    Section("Last 7 days") { val m = week.associateBy { it.day }; Bars((-6..0).map { (m[dayStr(it)]?.fgMs ?: 0L).toFloat() }) }
    Section("Top apps") { apps.sortedByDescending { it.systemMs ?: it.eventMs }.take(8).forEach { Text("${it.name}  ${dur(it.systemMs ?: it.eventMs)}  ·  ${it.launches} launches") }
        if (apps.isEmpty()) Text("No usage collected yet.") }
}

@Composable fun Apps(ctx: Context) {
    val dao = remember { Db.get(ctx).dao() }; val scope = rememberCoroutineScope(); val prefs = remember { Prefs(ctx) }
    val day = dayStr(); val rows by dao.appDaysFlow(day).collectAsState(emptyList()); val metas by dao.metasFlow().collectAsState(emptyList())
    var newCat by remember { mutableStateOf("") }; var cats by remember { mutableStateOf(prefs.categories) }
    Text("Apps today", style = MaterialTheme.typography.titleLarge)
    rows.sortedByDescending { it.systemMs ?: it.eventMs }.forEach { r ->
        Section(r.name) {
            Text("${dur(r.systemMs ?: r.eventMs)} · ${r.launches} launches (foreground sessions)")
            if (r.systemMs != null) Text("Android aggregate ${dur(r.systemMs)} · event-derived ${dur(r.eventMs)}", style = MaterialTheme.typography.bodySmall)
            var open by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { open = true }) { Text(r.category ?: "Uncategorised") }
                DropdownMenu(open, { open = false }) { cats.sorted().forEach { c -> DropdownMenuItem(text = { Text(c) }, onClick = { open = false
                    scope.launch(Dispatchers.IO) { dao.setMetaCategory(r.pkg, c); dao.recategorize(r.pkg, c, System.currentTimeMillis()); Scheduler.uploadWhenOnline(ctx) } }) } }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { scope.launch(Dispatchers.IO) { dao.setExcluded(r.pkg, true); dao.delAppDaysOf(r.pkg); SyncEngine.deleteCloudApp(ctx, r.pkg); Prefs(ctx).recompute = true; Scheduler.collectNow(ctx) } }) { Text("Exclude") }
                TextButton(onClick = { scope.launch(Dispatchers.IO) { dao.delAppDaysOf(r.pkg); dao.delIntervalsOf(r.pkg); SyncEngine.deleteCloudApp(ctx, r.pkg) } }) { Text("Delete history") }
            }
        }
    }
    if (rows.isEmpty()) Text("No apps yet. Use your phone, then pull to refresh by reopening this app.")
    Section("Add category") { OutlinedTextField(newCat, { newCat = it }, label = { Text("Category name") }, singleLine = true)
        Button(onClick = { if (newCat.isNotBlank()) { prefs.categories = prefs.categories + newCat.trim(); cats = prefs.categories; newCat = "" } }) { Text("Add") } }
    val ex = metas.filter { it.excluded }
    if (ex.isNotEmpty()) Section("Excluded apps") { ex.forEach { m -> Row(verticalAlignment = Alignment.CenterVertically) { Text(m.name, Modifier.weight(1f))
        TextButton(onClick = { scope.launch(Dispatchers.IO) { dao.setExcluded(m.pkg, false); Prefs(ctx).recompute = true; Scheduler.collectNow(ctx) } }) { Text("Include") } } } }
}

@Composable fun StatusTab(ctx: Context) {
    val dao = remember { Db.get(ctx).dao() }; val scope = rememberCoroutineScope()
    val pending by dao.pendingFlow().collectAsState(0)
    val snap by produceState(snapshot(ctx, pending), pending) { while (true) { value = snapshot(ctx, pending); delay(5000) } }
    var busy by remember { mutableStateOf(false) }
    Section("Monitoring status: ${snap.status}") { Text(snap.detail) }
    Section("Details") {
        Text("Usage access: ${if (snap.perm) "granted" else "missing"}"); Text("Last data collection: ${ts(snap.lastCollect)}")
        Text("Last cloud sync: ${ts(snap.lastSync)}"); Text("Records awaiting upload: ${snap.pending}")
        Text("Network: ${if (snap.online) "online" else "offline"}"); Text("Battery restriction: ${if (snap.battery) "detected" else "none"}")
    }
    Button(enabled = !busy, onClick = { busy = true; scope.launch { withContext(Dispatchers.Default) { SyncEngine.collectAndUpload(ctx) }; busy = false } }) { Text(if (busy) "Working…" else "Collect and sync now") }
    if (snap.battery) OutlinedButton(onClick = { try { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { } }) { Text("Open battery settings") }
}

@Composable fun SettingsTab(ctx: Context, onExport: () -> Unit) {
    val prefs = remember { Prefs(ctx) }; val scope = rememberCoroutineScope(); val dao = remember { Db.get(ctx).dao() }
    var url by rememberSaveable { mutableStateOf(prefs.supaUrl) }; var key by rememberSaveable { mutableStateOf(prefs.supaKey) }
    var email by rememberSaveable { mutableStateOf(prefs.email ?: "") }; var pw by rememberSaveable { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }; var signed by remember { mutableStateOf(prefs.signedIn) }
    var paused by remember { mutableStateOf(prefs.paused) }; var cloud by remember { mutableStateOf(prefs.cloudEnabled) }; var hide by remember { mutableStateOf(prefs.hideSystem) }
    Section("LIFEOS cloud account (Supabase)") {
        OutlinedTextField(url, { url = it }, label = { Text("Supabase project URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(key, { key = it }, label = { Text("Anon (public) key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pw, { pw = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Row { Button(onClick = { prefs.supaUrl = url; prefs.supaKey = key
            scope.launch { val e = withContext(Dispatchers.IO) { Supa(prefs).signIn(email.trim(), pw) }; signed = prefs.signedIn; msg = e ?: "Signed in"; if (e == null) { prefs.lastError = null; Scheduler.uploadWhenOnline(ctx) } } }) { Text("Sign in") }
            Spacer(Modifier.width(8.dp)); OutlinedButton(onClick = { prefs.signOut(); signed = false; msg = "Signed out" }) { Text("Sign out") } }
        Text(if (signed) "Signed in as ${prefs.email}" else "Not signed in", style = MaterialTheme.typography.bodySmall); if (msg.isNotBlank()) Text(msg)
    }
    Section("Controls") {
        @Composable fun sw(label: String, v: Boolean, f: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(v, f) }
        sw("Monitoring paused", paused) { paused = it; prefs.paused = it; if (!it) Scheduler.collectNow(ctx) }
        sw("Cloud synchronisation", cloud) { cloud = it; prefs.cloudEnabled = it; if (it) scope.launch(Dispatchers.IO) { SyncEngine.markAllDirty(ctx); Scheduler.uploadWhenOnline(ctx) } }
        sw("Hide system apps", hide) { hide = it; prefs.hideSystem = it; prefs.recompute = true; Scheduler.collectNow(ctx) }
    }
    Section("Your data") {
        Button(onClick = onExport) { Text("Export usage records (CSV)") }
        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { Db.get(ctx).clearAllTables(); Prefs(ctx).lastCollectEnd = 0 } }) { Text("Delete all local history") }
        OutlinedButton(onClick = { scope.launch { val e = SyncEngine.deleteCloud(ctx); cloud = prefs.cloudEnabled; msg = e ?: "Cloud records deleted. Cloud sync is now off." } }) { Text("Delete cloud records") }
    }
}
