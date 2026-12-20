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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.East
import androidx.compose.material.icons.filled.West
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.ministage.daemon.ShizukuDaemonClient
import com.example.ministage.daemon.ShizukuStatus
import com.example.ministage.ui.AppShortcut
import com.example.ministage.ui.DefaultShortcuts
import com.example.ministage.ui.EmptyStageSlotCard
import com.example.ministage.ui.MiniWindowState
import com.example.ministage.ui.RailPosition
import com.example.ministage.ui.SlotRect
import com.example.ministage.ui.StageSlot
import com.example.ministage.ui.StageWindowCard
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Origin-Workbench-style 3-slot Stage interface powered by Shizuku VirtualDisplays.
 *
 * - Top bar switches the 2 inactive preview cards between LEFT / RIGHT / TOP / BOTTOM.
 * - Soft keyboard translates the MAIN window upward without resizing it.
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
    val density = LocalDensity.current
    val status by shizukuClient.status.collectAsState()
    val windows = remember { mutableStateListOf<MiniWindowState>() }
    var railPosition by remember { mutableStateOf(RailPosition.LEFT) }
    var pickerTargetSlot by remember { mutableStateOf<StageSlot?>(null) }
    var showSwipeHint by remember { mutableStateOf(true) }

    // Captured once in composition; read inside offset{} so IME animation never recomposes the screen.
    val imeInsets = WindowInsets.ime

    fun runBoost() {
        val d = shizukuClient.daemon ?: return
        val pkgs = (listOf(context.packageName) + windows.map { it.packageName }).distinct().toTypedArray()
        runCatching { d.boostSession(pkgs) }
    }

    LaunchedEffect(status) {
        if (status == ShizukuStatus.READY) {
            runBoost()
        }
    }

    fun windowInSlot(slot: StageSlot): MiniWindowState? =
        windows.firstOrNull { it.slot == slot }

    fun swapToMain(clicked: MiniWindowState) {
        if (clicked.slot == StageSlot.MAIN) return
        val clickedSlot = clicked.slot
        val currentMain = windowInSlot(StageSlot.MAIN)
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
        runBoost()
    }

    val displayMetrics = context.resources.displayMetrics
    val phoneSwDp = context.resources.configuration.smallestScreenWidthDp.coerceAtLeast(360)
    val phoneAspect = (displayMetrics.widthPixels.toFloat() / displayMetrics.heightPixels.toFloat())
        .coerceIn(0.40f, 0.70f)
    var targetDisplayW by remember { mutableStateOf(900) }
    var targetDisplayH by remember { mutableStateOf((900f / phoneAspect).roundToInt()) }
    var targetDisplayDpi by remember { mutableStateOf((900f * 160f / phoneSwDp).roundToInt().coerceIn(240, 480)) }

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
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact top bar: rail position switcher (Left / Right / Top / Bottom)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .zIndex(25f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xB81B1F29))
                        .border(0.75.dp, Color(0x33FFFFFF), CircleShape)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val items = listOf(
                        RailPosition.LEFT to Icons.Default.West,
                        RailPosition.RIGHT to Icons.Default.East,
                        RailPosition.TOP to Icons.Default.ArrowUpward,
                        RailPosition.BOTTOM to Icons.Default.ArrowDownward
                    )
                    items.forEach { (pos, icon) ->
                        val selected = railPosition == pos
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) Color(0x44FFFFFF) else Color.Transparent)
                                .clickable { railPosition = pos }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = pos.label,
                                tint = if (selected) Color.White else Color(0xFFB0B8C8),
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = pos.label,
                                color = if (selected) Color.White else Color(0xFFB0B8C8),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    if (status == ShizukuStatus.READY) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0x284CAF50))
                                .clickable { runBoost() }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = "Boost",
                                tint = Color(0xFF81C784),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Boost",
                                color = Color(0xFF81C784),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            // Main Stage + Inactive Rail workspace
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val areaW = with(density) { maxWidth.toPx() }
                val areaH = with(density) { maxHeight.toPx() }
                val gapPx = with(density) { 14.dp.toPx() }
                val edgePadPx = with(density) { 10.dp.toPx() }

                val slotRects = computeSlotRects(
                    railPosition = railPosition,
                    areaW = areaW,
                    areaH = areaH,
                    phoneAspect = phoneAspect,
                    gapPx = gapPx,
                    edgePadPx = edgePadPx
                )
                val mainRect = slotRects.getValue(StageSlot.MAIN)

                // Cap VirtualDisplay width at 720px (aspect-locked) to cut GPU/memory load ~38%
                // across 3 simultaneous VirtualDisplays while keeping text crisp.
                val vdW = (mainRect.width.roundToInt() and 1.inv()).coerceIn(540, 720)
                val vdH = ((vdW / phoneAspect).roundToInt() and 1.inv()).coerceIn(640, 1800)
                val vdDpi = (vdW * 160f / phoneSwDp).roundToInt().coerceIn(200, 400)
                targetDisplayW = vdW
                targetDisplayH = vdH
                targetDisplayDpi = vdDpi

                // Deferred IME shift: read only inside offset{} so keyboard opening is 1:1 with zero lag.
                val imeShiftYProvider: () -> Float = {
                    val imeBottomPx = imeInsets.getBottom(density).toFloat()
                    val mainBottom = mainRect.y + mainRect.height
                    val overlap = (mainBottom + imeBottomPx) - areaH
                    val maxUp = (mainRect.y - edgePadPx).coerceAtLeast(0f)
                    if (imeBottomPx > 0f && overlap > 0f) {
                        -overlap.coerceAtMost(maxUp)
                    } else {
                        0f
                    }
                }

                // Draw frosted '+' placeholders for empty slots
                StageSlot.entries.forEach { slot ->
                    if (windowInSlot(slot) == null) {
                        EmptyStageSlotCard(
                            rect = slotRects.getValue(slot),
                            isMain = slot == StageSlot.MAIN,
                            railPosition = railPosition,
                            enabled = status == ShizukuStatus.READY,
                            onClick = { pickerTargetSlot = slot }
                        )
                    }
                }

                // Persistent VirtualDisplay cards (keyed by id so swaps never reload apps)
                windows.forEach { win ->
                    key(win.id) {
                        StageWindowCard(
                            window = win,
                            targetRect = slotRects.getValue(win.slot),
                            railPosition = railPosition,
                            imeShiftYProvider = imeShiftYProvider,
                            daemon = shizukuClient.daemon,
                            onSwapToMain = { swapToMain(win) },
                            onRemove = { windows.remove(win) },
                            onReplace = { pickerTargetSlot = win.slot }
                        )
                    }
                }

                // One-time dismissible swipe hint matching current rail direction
                val hasSideWindow = windows.any { it.slot.isSide }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showSwipeHint && hasSideWindow,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .zIndex(20f)
                ) {
                    val dirWord = when (railPosition) {
                        RailPosition.LEFT -> "left"
                        RailPosition.RIGHT -> "right"
                        RailPosition.TOP -> "up"
                        RailPosition.BOTTOM -> "down"
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xE03A3D45))
                            .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Swipe $dirWord on a side app to remove",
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
                            .padding(top = 8.dp, start = 16.dp, end = 16.dp)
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
    }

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
                        StageSlot.SIDE_TOP -> "Add to Slot 1"
                        StageSlot.SIDE_BOTTOM -> "Add to Slot 2"
                    }
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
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

/**
 * Computes aspect-locked rects for MAIN + 2 inactive slots for all 4 rail positions.
 */
private fun computeSlotRects(
    railPosition: RailPosition,
    areaW: Float,
    areaH: Float,
    phoneAspect: Float,
    gapPx: Float,
    edgePadPx: Float
): Map<StageSlot, SlotRect> {
    return when (railPosition) {
        RailPosition.LEFT, RailPosition.RIGHT -> {
            val maxMainW = areaW * 0.73f
            val maxMainH = areaH * 0.88f
            val mainW: Float
            val mainH: Float
            if (maxMainW / phoneAspect <= maxMainH) {
                mainW = maxMainW
                mainH = maxMainW / phoneAspect
            } else {
                mainH = maxMainH
                mainW = maxMainH * phoneAspect
            }
            val mainY = (areaH - mainH) / 2f
            val mainX = if (railPosition == RailPosition.LEFT) {
                areaW - mainW - edgePadPx
            } else {
                edgePadPx
            }

            val availSideW = (areaW - mainW - edgePadPx * 2f - gapPx).coerceAtLeast(150f)
            val maxSideH = ((areaH * 0.76f) - gapPx) / 2f
            val sideW: Float
            val sideH: Float
            if (availSideW / phoneAspect <= maxSideH) {
                sideW = availSideW
                sideH = availSideW / phoneAspect
            } else {
                sideH = maxSideH
                sideW = maxSideH * phoneAspect
            }
            val sideX = if (railPosition == RailPosition.LEFT) {
                edgePadPx
            } else {
                areaW - sideW - edgePadPx
            }
            val railTopY = (areaH - (sideH * 2f + gapPx)) / 2f

            mapOf(
                StageSlot.MAIN to SlotRect(mainX, mainY, mainW, mainH),
                StageSlot.SIDE_TOP to SlotRect(sideX, railTopY, sideW, sideH),
                StageSlot.SIDE_BOTTOM to SlotRect(sideX, railTopY + sideH + gapPx, sideW, sideH)
            )
        }

        RailPosition.TOP, RailPosition.BOTTOM -> {
            val railH = (areaH * 0.19f).coerceAtLeast(170f)
            val sideH = railH
            val sideW = sideH * phoneAspect
            val sidePairW = sideW * 2f + gapPx
            val sideStartX = (areaW - sidePairW) / 2f
            val sideY = if (railPosition == RailPosition.TOP) {
                edgePadPx
            } else {
                areaH - sideH - edgePadPx
            }

            val maxMainH = (areaH - railH - edgePadPx * 2f - gapPx).coerceAtLeast(360f)
            val maxMainW = areaW * 0.90f
            val mainW: Float
            val mainH: Float
            if (maxMainW / phoneAspect <= maxMainH) {
                mainW = maxMainW
                mainH = maxMainW / phoneAspect
            } else {
                mainH = maxMainH
                mainW = maxMainH * phoneAspect
            }
            val mainX = (areaW - mainW) / 2f
            val mainY = if (railPosition == RailPosition.TOP) {
                sideY + sideH + gapPx + ((maxMainH - mainH) / 2f)
            } else {
                edgePadPx + ((maxMainH - mainH) / 2f)
            }

            mapOf(
                StageSlot.MAIN to SlotRect(mainX, mainY, mainW, mainH),
                StageSlot.SIDE_TOP to SlotRect(sideStartX, sideY, sideW, sideH),
                StageSlot.SIDE_BOTTOM to SlotRect(sideStartX + sideW + gapPx, sideY, sideW, sideH)
            )
        }
    }
}
