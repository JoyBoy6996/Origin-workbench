package com.example.ministage

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.ministage.daemon.ShizukuDaemonClient
import com.example.ministage.daemon.ShizukuStatus
import com.example.ministage.ui.AppShortcut
import com.example.ministage.ui.DefaultShortcuts
import com.example.ministage.ui.EmptyStageSlotCard
import com.example.ministage.ui.MiniWindowState
import com.example.ministage.ui.SlotRect
import com.example.ministage.ui.StageSlot
import com.example.ministage.ui.StageWindowCard
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Origin-Workbench-style 3-slot Stage interface powered by Shizuku VirtualDisplays.
 *
 * - Right side: 1 large interactive MAIN window
 * - Left side: 2 angled 3D-perspective SIDE cards (tap to swap with MAIN, swipe left to remove)
 * - Empty slots show a frosted '+' card to add any app
 */
class MainActivity : ComponentActivity() {

    private lateinit var shizukuClient: ShizukuDaemonClient

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        shizukuClient = ShizukuDaemonClient(packageName)
        shizukuClient.start()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                StageWorkbenchScreen(shizukuClient = shizukuClient)
            }
        }
    }

    override fun onDestroy() {
        shizukuClient.stop()
        super.onDestroy()
    }
}

@Composable
private fun StageWorkbenchScreen(shizukuClient: ShizukuDaemonClient) {
    val context = LocalContext.current
    val status by shizukuClient.status.collectAsState()
    val windows = remember { mutableStateListOf<MiniWindowState>() }
    var pickerTargetSlot by remember { mutableStateOf<StageSlot?>(null) }
    var showSwipeHint by remember { mutableStateOf(true) }

    fun windowInSlot(slot: StageSlot): MiniWindowState? =
        windows.firstOrNull { it.slot == slot }

    fun swapToMain(clicked: MiniWindowState) {
        if (clicked.slot == StageSlot.MAIN) return
        val clickedSlot = clicked.slot
        val currentMain = windowInSlot(StageSlot.MAIN)
        // Swap slot assignments in place so neither VirtualDisplay is torn down or reloaded.
        clicked.slot = StageSlot.MAIN
        if (currentMain != null) {
            currentMain.slot = clickedSlot
        }
    }

    fun openAppInSlot(
        shortcut: AppShortcut,
        slot: StageSlot,
        displayWidth: Int,
        displayHeight: Int,
        displayDpi: Int
    ) {
        val existing = windows.firstOrNull { it.componentName == shortcut.componentName }
        if (existing != null) {
            if (existing.slot != slot) {
                val occupant = windowInSlot(slot)
                val oldSlot = existing.slot
                existing.slot = slot
                occupant?.slot = oldSlot
            }
            return
        }
        // If replacing an existing app in this slot, remove it first.
        windowInSlot(slot)?.let { windows.remove(it) }
        windows.add(
            MiniWindowState(
                id = UUID.randomUUID().toString(),
                label = shortcut.label,
                packageName = shortcut.packageName,
                componentName = shortcut.componentName,
                initialSlot = slot,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
                displayDpi = displayDpi
            )
        )
    }

    // Track current VirtualDisplay specs computed from the real workspace size & phone DPI
    val displayMetrics = context.resources.displayMetrics
    val phoneSwDp = context.resources.configuration.smallestScreenWidthDp.coerceAtLeast(360)
    val phoneAspect = (displayMetrics.widthPixels.toFloat() / displayMetrics.heightPixels.toFloat())
        .coerceIn(0.40f, 0.70f)
    var targetDisplayW by remember { mutableStateOf(900) }
    var targetDisplayH by remember { mutableStateOf((900f / phoneAspect).roundToInt()) }
    var targetDisplayDpi by remember { mutableStateOf((900f * 160f / phoneSwDp).roundToInt().coerceIn(240, 480)) }

    // Dark frosted gradient backdrop matching the reference Stage aesthetic
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF4A4E59),
                        Color(0xFF20232B),
                        Color(0xFF0E1015)
                    )
                )
            )
            .safeDrawingPadding()
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val areaW = with(density) { maxWidth.toPx() }
            val areaH = with(density) { maxHeight.toPx() }
            val gapPx = with(density) { 16.dp.toPx() }

            // Geometry locked to the phone's real aspect ratio so NOTHING ever squishes.
            // Right MAIN stage (~73% width, max 84% height, vertically centered)
            val maxMainW = areaW * 0.73f
            val maxMainH = areaH * 0.84f
            val mainH: Float
            val mainW: Float
            if (maxMainW / phoneAspect <= maxMainH) {
                mainW = maxMainW
                mainH = maxMainW / phoneAspect
            } else {
                mainH = maxMainH
                mainW = maxMainH * phoneAspect
            }
            val mainX = areaW - mainW - with(density) { 10.dp.toPx() }
            val mainY = (areaH - mainH) / 2f

            // Match VirtualDisplay buffer to the exact Main Stage pixel size (even integers)
            // and scale DPI to match the phone's real smallestScreenWidthDp.
            val vdW = (mainW.roundToInt() and 1.inv()).coerceIn(640, 1280)
            val vdH = (mainH.roundToInt() and 1.inv()).coerceIn(640, 2800)
            val vdDpi = (vdW * 160f / phoneSwDp).roundToInt().coerceIn(220, 480)
            targetDisplayW = vdW
            targetDisplayH = vdH
            targetDisplayDpi = vdDpi

            // Left 2-slot angled rail locked to the EXACT same aspect ratio (zero squish)
            val sideX = areaW * 0.025f
            val availLeftW = (mainX - sideX - with(density) { 12.dp.toPx() }).coerceAtLeast(160f)
            val maxSideH = ((areaH * 0.76f) - gapPx) / 2f
            val sideW: Float
            val sideH: Float
            if (availLeftW / phoneAspect <= maxSideH) {
                sideW = availLeftW
                sideH = availLeftW / phoneAspect
            } else {
                sideH = maxSideH
                sideW = maxSideH * phoneAspect
            }
            val railTotalH = sideH * 2f + gapPx
            val railTopY = (areaH - railTotalH) / 2f

            val slotRects = mapOf(
                StageSlot.MAIN to SlotRect(mainX, mainY, mainW, mainH),
                StageSlot.SIDE_TOP to SlotRect(sideX, railTopY, sideW, sideH),
                StageSlot.SIDE_BOTTOM to SlotRect(sideX, railTopY + sideH + gapPx, sideW, sideH)
            )

            // Draw frosted '+' placeholders for empty slots
            StageSlot.entries.forEach { slot ->
                if (windowInSlot(slot) == null) {
                    val rect = slotRects.getValue(slot)
                    EmptyStageSlotCard(
                        rect = rect,
                        isMain = slot == StageSlot.MAIN,
                        enabled = status == ShizukuStatus.READY,
                        onClick = { pickerTargetSlot = slot }
                    )
                }
            }

            // Render active windows keyed by window.id so TextureViews stay alive across swaps
            windows.forEach { win ->
                key(win.id) {
                    StageWindowCard(
                        window = win,
                        targetRect = slotRects.getValue(win.slot),
                        daemon = shizukuClient.daemon,
                        onSwapToMain = { swapToMain(win) },
                        onRemove = { windows.remove(win) },
                        onReplace = { pickerTargetSlot = win.slot }
                    )
                }
            }

            // One-time dismissible hint over the rail edge (matches reference screenshot)
            val hasSideWindow = windows.any { it.slot.isSide }
            AnimatedVisibility(
                visible = showSwipeHint && hasSideWindow,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .zIndex(20f)
                    .offset {
                        IntOffset(
                            (mainX + with(density) { 12.dp.toPx() }).roundToInt(),
                            (railTopY + sideH - with(density) { 20.dp.toPx() }).roundToInt()
                        )
                    }
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xE03A3D45))
                        .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Swipe left to delete app",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    IconButton(
                        onClick = { showSwipeHint = false },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss hint",
                            tint = Color(0xFFD0D5E0),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Compact Shizuku status banner (only visible until Shizuku is ready)
            if (status != ShizukuStatus.READY) {
                Surface(
                    color = Color(0xE61F2430),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp, start = 16.dp, end = 16.dp)
                        .zIndex(30f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = when (status) {
                                ShizukuStatus.CONNECTING -> "Connecting to Shizuku..."
                                ShizukuStatus.NEEDS_PERMISSION -> "Grant Shizuku permission to start"
                                ShizukuStatus.NOT_RUNNING -> "Shizuku is not running"
                                ShizukuStatus.READY -> ""
                            },
                            color = Color(0xFFFFCC80),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(onClick = { shizukuClient.requestPermission() }) {
                            Text(if (status == ShizukuStatus.NEEDS_PERMISSION) "Grant" else "Retry")
                        }
                    }
                }
            }
        }
    }

    // Compact App Picker when tapping '+' or Replace
    pickerTargetSlot?.let { targetSlot ->
        val installed = remember {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { info ->
                    val ai = info.activityInfo ?: return@mapNotNull null
                    AppShortcut(
                        label = info.loadLabel(pm).toString(),
                        packageName = ai.packageName,
                        componentName = "${ai.packageName}/${ai.name}"
                    )
                }
                .distinctBy { it.componentName }
                .sortedBy { it.label.lowercase() }
        }

        AlertDialog(
            onDismissRequest = { pickerTargetSlot = null },
            title = {
                Text(
                    when (targetSlot) {
                        StageSlot.MAIN -> "Open in Main Window"
                        StageSlot.SIDE_TOP -> "Add to Top Left Slot"
                        StageSlot.SIDE_BOTTOM -> "Add to Bottom Left Slot"
                    }
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Quick-launch shortcuts pinned at top
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DefaultShortcuts.forEach { shortcut ->
                            FilterChip(
                                selected = windows.any { it.componentName == shortcut.componentName },
                                onClick = {
                                    openAppInSlot(shortcut, targetSlot, targetDisplayW, targetDisplayH, targetDisplayDpi)
                                    pickerTargetSlot = null
                                },
                                label = { Text(shortcut.label) }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp)
                    ) {
                        items(installed) { app ->
                            Text(
                                text = app.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        openAppInSlot(app, targetSlot, targetDisplayW, targetDisplayH, targetDisplayDpi)
                                        pickerTargetSlot = null
                                    }
                                    .padding(vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickerTargetSlot = null }) { Text("Close") }
            }
        )
    }
}
