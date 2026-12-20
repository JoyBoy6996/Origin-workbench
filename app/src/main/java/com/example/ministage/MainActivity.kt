package com.example.ministage

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ministage.daemon.ShizukuDaemonClient
import com.example.ministage.daemon.ShizukuStatus
import com.example.ministage.ui.AppShortcut
import com.example.ministage.ui.DefaultShortcuts
import com.example.ministage.ui.LayoutPreset
import com.example.ministage.ui.MiniWindowState
import com.example.ministage.ui.VirtualWindowHost
import java.util.UUID

/**
 * Minimal Stage Manager / VirtualDisplay prototype powered by Shizuku.
 *
 * Pre-configured with Chrome, NagramX (Telegram), and X, plus a picker for any installed app.
 * Defaults to a cap of 3 live VirtualDisplays so 8 GB RAM devices stay smooth.
 */
class MainActivity : ComponentActivity() {

    private lateinit var shizukuClient: ShizukuDaemonClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shizukuClient = ShizukuDaemonClient(packageName)
        shizukuClient.start()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                MiniStageScreen(shizukuClient = shizukuClient)
            }
        }
    }

    override fun onDestroy() {
        shizukuClient.stop()
        super.onDestroy()
    }
}

private const val MAX_LIVE_WINDOWS = 3

@Composable
private fun MiniStageScreen(shizukuClient: ShizukuDaemonClient) {
    val context = LocalContext.current
    val status by shizukuClient.status.collectAsState()
    val windows = remember { mutableStateListOf<MiniWindowState>() }
    var topZ by remember { mutableFloatStateOf(1f) }
    var focusedId by remember { mutableStateOf<String?>(null) }
    var showAppPicker by remember { mutableStateOf(false) }

    fun focusWindow(w: MiniWindowState) {
        topZ += 1f
        w.zIndex = topZ
        w.isParked = false
        focusedId = w.id
    }

    fun applyLayout(preset: LayoutPreset, areaW: Float, areaH: Float) {
        val visible = windows.filterNot { it.isParked }
        if (visible.isEmpty()) return
        val pad = 16f

        when (preset) {
            LayoutPreset.CASCADE -> {
                val w = (areaW * 0.62f).coerceAtLeast(320f)
                val h = (areaH * 0.66f).coerceAtLeast(420f)
                visible.forEachIndexed { idx, win ->
                    win.x = pad + idx * 56f
                    win.y = pad + idx * 72f
                    win.widthPx = w
                    win.heightPx = h
                }
            }

            LayoutPreset.SIDE_BY_SIDE -> {
                val count = visible.size
                val colW = ((areaW - pad * (count + 1)) / count).coerceAtLeast(280f)
                val h = (areaH - pad * 2).coerceAtLeast(400f)
                visible.forEachIndexed { idx, win ->
                    win.x = pad + idx * (colW + pad)
                    win.y = pad
                    win.widthPx = colW
                    win.heightPx = h
                }
            }

            LayoutPreset.GRID -> {
                val cols = if (visible.size <= 1) 1 else 2
                val rows = (visible.size + cols - 1) / cols
                val cellW = ((areaW - pad * (cols + 1)) / cols).coerceAtLeast(280f)
                val cellH = ((areaH - pad * (rows + 1)) / rows).coerceAtLeast(320f)
                visible.forEachIndexed { idx, win ->
                    val col = idx % cols
                    val row = idx / cols
                    win.x = pad + col * (cellW + pad)
                    win.y = pad + row * (cellH + pad)
                    win.widthPx = cellW
                    win.heightPx = cellH
                }
            }

            LayoutPreset.STAGE -> {
                // Focused window on the right; other active windows stacked in a left rail.
                val focused = visible.find { it.id == focusedId } ?: visible.last()
                val rail = visible.filterNot { it.id == focused.id }
                val railW = if (rail.isEmpty()) 0f else (areaW * 0.28f).coerceAtLeast(210f)
                val mainX = if (rail.isEmpty()) pad else railW + pad * 2
                focused.x = mainX
                focused.y = pad
                focused.widthPx = (areaW - mainX - pad).coerceAtLeast(320f)
                focused.heightPx = (areaH - pad * 2).coerceAtLeast(420f)

                if (rail.isNotEmpty()) {
                    val slotH = ((areaH - pad * (rail.size + 1)) / rail.size).coerceAtLeast(220f)
                    rail.forEachIndexed { idx, win ->
                        win.x = pad
                        win.y = pad + idx * (slotH + pad)
                        win.widthPx = railW
                        win.heightPx = slotH
                    }
                }
            }
        }
    }

    fun openShortcut(shortcut: AppShortcut, areaW: Float, areaH: Float) {
        val existing = windows.find { it.componentName == shortcut.componentName }
        if (existing != null) {
            focusWindow(existing)
            return
        }
        // Cap live windows for 8 GB RAM headroom by parking the oldest visible window.
        val liveCount = windows.count { !it.isParked }
        if (liveCount >= MAX_LIVE_WINDOWS) {
            windows.firstOrNull { !it.isParked }?.isParked = true
        }
        val offsetIndex = windows.size % 3
        topZ += 1f
        val win = MiniWindowState(
            id = UUID.randomUUID().toString(),
            label = shortcut.label,
            componentName = shortcut.componentName,
            initialX = 24f + offsetIndex * 56f,
            initialY = 24f + offsetIndex * 72f,
            initialWidthPx = (areaW * 0.60f).coerceAtLeast(340f),
            initialHeightPx = (areaH * 0.64f).coerceAtLeast(480f)
        ).apply {
            zIndex = topZ
        }
        windows.add(win)
        focusedId = win.id
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1015))
            .safeDrawingPadding()
    ) {
        // Top status & layout bar
        Surface(color = Color(0xFF171A21), tonalElevation = 2.dp) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("MiniStage Prototype", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        Text(
                            text = when (status) {
                                ShizukuStatus.READY -> "Shizuku ready (UID 2000) • Live: ${windows.count { !it.isParked }}/$MAX_LIVE_WINDOWS"
                                ShizukuStatus.CONNECTING -> "Connecting to Shizuku daemon..."
                                ShizukuStatus.NEEDS_PERMISSION -> "Shizuku permission required"
                                ShizukuStatus.NOT_RUNNING -> "Shizuku service not running"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (status == ShizukuStatus.READY) Color(0xFF81C784) else Color(0xFFFFB74D)
                        )
                    }
                    if (status != ShizukuStatus.READY) {
                        Button(onClick = { shizukuClient.requestPermission() }) {
                            Text(if (status == ShizukuStatus.NEEDS_PERMISSION) "Grant" else "Retry")
                        }
                    }
                }
            }
        }

        // Main Workspace Canvas
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val density = LocalDensity.current
            val areaW = with(density) { maxWidth.toPx() }
            val areaH = with(density) { maxHeight.toPx() }

            if (windows.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Tap Chrome, NagramX, or X below to open them in simultaneous VirtualDisplay mini-windows.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF8A93A6),
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }

            // Render visible windows
            windows.filterNot { it.isParked }.forEach { win ->
                VirtualWindowHost(
                    window = win,
                    daemon = shizukuClient.daemon,
                    isFocused = focusedId == win.id,
                    onFocus = { focusWindow(win) },
                    onPark = { win.isParked = true },
                    onClose = { windows.remove(win) }
                )
            }

            // Bottom Dock + Layout Preset Strip
            Surface(
                color = Color(0xEE171A21),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DefaultShortcuts.forEach { shortcut ->
                            val isOpen = windows.any { it.componentName == shortcut.componentName }
                            FilterChip(
                                selected = isOpen,
                                onClick = { openShortcut(shortcut, areaW, areaH) },
                                label = { Text(shortcut.label) },
                                enabled = status == ShizukuStatus.READY
                            )
                        }
                        OutlinedButton(
                            onClick = { showAppPicker = true },
                            enabled = status == ShizukuStatus.READY
                        ) {
                            Text("+ App")
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LayoutPreset.entries.forEach { preset ->
                            TextButton(
                                onClick = { applyLayout(preset, areaW, areaH) },
                                enabled = windows.any { !it.isParked }
                            ) {
                                Text(preset.label)
                            }
                        }
                        val parked = windows.filter { it.isParked }
                        if (parked.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            parked.forEach { p ->
                                TextButton(onClick = { focusWindow(p) }) {
                                    Text("Restore ${p.label}", color = Color(0xFF90CAF9))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAppPicker) {
        val installed = remember {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { info ->
                    val ai = info.activityInfo ?: return@mapNotNull null
                    AppShortcut(
                        label = info.loadLabel(pm).toString(),
                        componentName = "${ai.packageName}/${ai.name}"
                    )
                }
                .distinctBy { it.componentName }
                .sortedBy { it.label.lowercase() }
        }
        AlertDialog(
            onDismissRequest = { showAppPicker = false },
            title = { Text("Open App in Mini Window") },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(installed) { app ->
                        Text(
                            text = app.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showAppPicker = false
                                    openShortcut(app, 1080f, 1800f)
                                }
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppPicker = false }) { Text("Close") }
            }
        )
    }
}
