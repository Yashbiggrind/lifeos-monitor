package com.lifeos.monitor

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.lifeos.monitor.collect.UsageCollector
import com.lifeos.monitor.data.Db
import com.lifeos.monitor.sync.SyncEngine
import com.lifeos.monitor.ui.MonitorApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val perm = mutableStateOf(false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
            uri?.let { u -> lifecycleScope.launch(Dispatchers.IO) {
                val rows = Db.get(this@MainActivity).dao().allAppDays()
                contentResolver.openOutputStream(u)?.bufferedWriter()?.use { w ->
                    w.write("day,package,app,event_ms,system_ms,launches,category\n")
                    rows.forEach { r -> w.write("${r.day},${r.pkg},\"${r.name.replace("\"", "'")}\",${r.eventMs},${r.systemMs ?: ""},${r.launches},${r.category ?: ""}\n") }
                }
            } }
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { MonitorApp(perm.value, onExport = { export.launch("lifeos-usage.csv") }) }
            }
        }
    }
    // Re-check permission and refresh whenever the app returns to the foreground (also after Settings).
    override fun onResume() {
        super.onResume()
        perm.value = UsageCollector.hasPermission(this)
        if (perm.value) lifecycleScope.launch { withContext(Dispatchers.Default) { SyncEngine.collectAndUpload(applicationContext) } }
    }
}
