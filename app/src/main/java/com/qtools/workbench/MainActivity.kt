package com.qtools.workbench

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.East
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.West
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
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
import com.qtools.workbench.daemon.ShizukuDaemonClient
import com.qtools.workbench.daemon.ShizukuStatus
import com.qtools.workbench.ui.AppCatalog
import com.qtools.workbench.ui.AppEntry
import com.qtools.workbench.ui.EmptyStageSlotCard
import com.qtools.workbench.ui.MiniWindowState
import com.qtools.workbench.ui.RailPosition
import com.qtools.workbench.ui.SlotRect
import com.qtools.workbench.ui.StageSlot
import com.qtools.workbench.ui.StageWindowCard
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Workbench — 3-slot Stage multitasking powered by Shizuku VirtualDisplays.
 */
class MainActivity : ComponentActivity() {

    private lateinit var shizukuClient: ShizukuDaemonClient
    private lateinit var appCatalog: AppCatalog

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        shizukuClient = ShizukuDaemonClient(packageName)
        shizukuClient.start()
        appCatalog = AppCatalog(this)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                WorkbenchScreen(
                    shizukuClient = shizukuClient,
                    appCatalog = appCatalog
                )
            }
        }
    }

    override fun onDestroy() {
        shizukuClient.stop()
        super.onDestroy()
    }
}

@Composable
private fun WorkbenchScreen(
    shizukuClient: ShizukuDaemonClient,
    appCatalog: AppCatalog
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val status by shizukuClient.status.collectAsState()
    val catalogApps by appCatalog.apps.collectAsState()
    val favoriteSet by appCatalog.favorites.collectAsState()
    val isCatalogLoading by appCatalog.isLoading.collectAsState()

    val windows = remember { mutableStateListOf<MiniWindowState>() }
    var railPosition by remember { mutableStateOf(RailPosition.LEFT) }
    var pickerTargetSlot by remember { mutableStateOf<StageSlot?>(null) }
    var showSwipeHint by remember { mutableStateOf(true) }
    var diagnosticsText by remember { mutableStateOf<String?>(null) }
    var romErrorBanner by remember { mutableStateOf("") }

    val imeInsets = WindowInsets.ime

    // Preload all launcher apps + icons once on startup so '+' opens instantaneously.
    LaunchedEffect(Unit) {
        appCatalog.preloadIfNeeded()
    }

    fun runBoost() {
        val d = shizukuClient.daemon ?: return
        val pkgs = (listOf(context.packageName) + windows.map { it.packageName }).distinct().toTypedArray()
        runCatching { d.boostSession(pkgs) }
    }

    fun windowInSlot(slot: StageSlot): MiniWindowState? =
        windows.firstOrNull { it.slot == slot }

    // Poll the MAIN VirtualDisplay's orientation so landscape apps automatically
    // rotate MAIN (preserving exact screen aspect ratio) and move side apps to TOP.
    val mainWindow = windowInSlot(StageSlot.MAIN)
    LaunchedEffect(status, mainWindow?.id, mainWindow?.displayId) {
        while (status == ShizukuStatus.READY && mainWindow != null) {
            val id = mainWindow.displayId
            if (id >= 0) {
                val land = runCatching { shizukuClient.daemon?.isDisplayLandscape(id) ?: false }
                    .getOrDefault(false)
                if (mainWindow.isLandscape != land) {
                    mainWindow.isLandscape = land
                }
            }
            kotlinx.coroutines.delay(450)
        }
    }

    LaunchedEffect(status) {
        if (status == ShizukuStatus.READY) {
            runBoost()
        }
    }

    LaunchedEffect(status, windows.size) {
        if (status == ShizukuStatus.READY && windows.isNotEmpty()) {
            kotlinx.coroutines.delay(1200)
            romErrorBanner = runCatching { shizukuClient.daemon?.lastError.orEmpty() }.getOrDefault("")
        } else if (windows.isEmpty()) {
            romErrorBanner = ""
        }
    }

    fun compactSideSlots() {
        val sideWins = StageSlot.SIDE_SLOTS.mapNotNull { slot -> windowInSlot(slot) }
        sideWins.forEachIndexed { idx, win ->
            win.slot = StageSlot.SIDE_SLOTS[idx]
        }
    }

    fun removeWindow(win: MiniWindowState) {
        windows.remove(win)
        compactSideSlots()
    }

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
        app: AppEntry,
        slot: StageSlot,
        displayWidth: Int,
        displayHeight: Int,
        displayDpi: Int
    ) {
        val existing = windows.firstOrNull { it.componentName == app.componentName }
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
                label = app.label,
                packageName = app.packageName,
                componentName = app.componentName,
                initialSlot = slot,
                baseDisplayWidth = displayWidth,
                baseDisplayHeight = displayHeight,
                displayDpi = displayDpi
            )
        )
        runBoost()
    }

    val displayMetrics = context.resources.displayMetrics
    val phoneSwDp = context.resources.configuration.smallestScreenWidthDp.coerceAtLeast(360)
    // Support phones, foldables, tablets, and landscape cleanly.
    val phoneAspect = (displayMetrics.widthPixels.toFloat() / displayMetrics.heightPixels.toFloat())
        .coerceIn(0.35f, 1.85f)
    var targetDisplayW by remember { mutableStateOf(720) }
    var targetDisplayH by remember { mutableStateOf((720f / phoneAspect).roundToInt()) }
    var targetDisplayDpi by remember { mutableStateOf((720f * 160f / phoneSwDp).roundToInt().coerceIn(200, 400)) }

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
            // Compact top bar: rail position switcher + Boost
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
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = pos.label,
                                tint = if (selected) Color.White else Color(0xFFB0B8C8),
                                modifier = Modifier.size(14.dp)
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
                        IconButton(
                            onClick = {
                                diagnosticsText = runCatching {
                                    shizukuClient.daemon?.diagnostics
                                }.getOrNull() ?: "Daemon not connected"
                            },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "ROM Diagnostics",
                                tint = Color(0xFFB0B8C8),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val areaW = with(density) { maxWidth.toPx() }
                val areaH = with(density) { maxHeight.toPx() }
                val gapPx = with(density) { 10.dp.toPx() }
                val edgePadPx = with(density) { 10.dp.toPx() }

                val isMainLandscape = mainWindow?.isLandscape == true
                // Auto-move side apps to TOP when Main app enters landscape; restore user choice otherwise.
                val effectiveRailPosition = if (isMainLandscape) RailPosition.TOP else railPosition
                val mainAspect = if (isMainLandscape) (1f / phoneAspect) else phoneAspect

                val visibleSideCount = StageSlot.SIDE_SLOTS.count { windowInSlot(it) != null }
                // Progressive '+' reveal:
                // - Start (no MAIN app): 0 side slots shown, only MAIN '+'
                // - MAIN open: show filled side apps + 1 '+' slot (up to 4 total side slots)
                val nextSideAddSlot = if (mainWindow != null && visibleSideCount < StageSlot.SIDE_SLOTS.size) {
                    StageSlot.SIDE_SLOTS[visibleSideCount]
                } else {
                    null
                }
                val activeSideSlotCount = (visibleSideCount + if (nextSideAddSlot != null) 1 else 0)
                    .coerceAtLeast(1)

                val slotRects = computeSlotRects(
                    railPosition = effectiveRailPosition,
                    areaW = areaW,
                    areaH = areaH,
                    phoneAspect = phoneAspect,
                    mainAspect = mainAspect,
                    sideCount = activeSideSlotCount,
                    gapPx = gapPx,
                    edgePadPx = edgePadPx
                )
                val mainRect = slotRects.getValue(StageSlot.MAIN)

                // Portrait base dimensions for new VirtualDisplays (swapped automatically when isLandscape=true)
                val baseRefW = if (isMainLandscape) mainRect.height else mainRect.width
                val vdW = (baseRefW.roundToInt() and 1.inv()).coerceIn(540, 720)
                val vdH = ((vdW / phoneAspect).roundToInt() and 1.inv()).coerceIn(640, 1800)
                val vdDpi = (vdW * 160f / phoneSwDp).roundToInt().coerceIn(200, 400)
                targetDisplayW = vdW
                targetDisplayH = vdH
                targetDisplayDpi = vdDpi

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

                // Show MAIN '+' only if MAIN is empty; show ONLY 1 side '+' if MAIN is open & < 4 side apps.
                if (mainWindow == null) {
                    EmptyStageSlotCard(
                        rect = mainRect,
                        isMain = true,
                        railPosition = effectiveRailPosition,
                        enabled = status == ShizukuStatus.READY,
                        onClick = { pickerTargetSlot = StageSlot.MAIN }
                    )
                } else if (nextSideAddSlot != null) {
                    EmptyStageSlotCard(
                        rect = slotRects.getValue(nextSideAddSlot),
                        isMain = false,
                        railPosition = effectiveRailPosition,
                        enabled = status == ShizukuStatus.READY,
                        onClick = { pickerTargetSlot = nextSideAddSlot }
                    )
                }

                windows.forEach { win ->
                    key(win.id) {
                        StageWindowCard(
                            window = win,
                            targetRect = slotRects.getValue(win.slot),
                            railPosition = effectiveRailPosition,
                            imeShiftYProvider = imeShiftYProvider,
                            daemon = shizukuClient.daemon,
                            onSwapToMain = { swapToMain(win) },
                            onRemove = { removeWindow(win) },
                            onReplace = { pickerTargetSlot = win.slot }
                        )
                    }
                }

                val hasSideWindow = windows.any { it.slot.isSide }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showSwipeHint && hasSideWindow,
                    enter = androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .zIndex(20f)
                ) {
                    val dirWord = when (effectiveRailPosition) {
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

                if (romErrorBanner.isNotEmpty()) {
                    Surface(
                        color = Color(0xEB2B1D1D),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp, start = 16.dp, end = 16.dp)
                            .zIndex(29f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = romErrorBanner,
                                color = Color(0xFFFFAB91),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { romErrorBanner = "" },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss",
                                    tint = Color(0xFFFFAB91),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }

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

    diagnosticsText?.let { info ->
        AlertDialog(
            onDismissRequest = { diagnosticsText = null },
            title = { Text("ROM Compatibility") },
            text = { Text(info, style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                TextButton(onClick = { diagnosticsText = null }) { Text("Close") }
            }
        )
    }

    pickerTargetSlot?.let { targetSlot ->
        AppPickerDialog(
            targetSlot = targetSlot,
            apps = catalogApps,
            favorites = favoriteSet,
            isLoading = isCatalogLoading,
            onToggleFavorite = { appCatalog.toggleFavorite(it) },
            onRefresh = { scope.launch { appCatalog.preloadIfNeeded(forceRefresh = true) } },
            onSelectApp = { app ->
                openAppInSlot(app, targetSlot, targetDisplayW, targetDisplayH, targetDisplayDpi)
                pickerTargetSlot = null
            },
            onDismiss = { pickerTargetSlot = null }
        )
    }
}

@Composable
private fun AppPickerDialog(
    targetSlot: StageSlot,
    apps: List<AppEntry>,
    favorites: Set<String>,
    isLoading: Boolean,
    onToggleFavorite: (String) -> Unit,
    onRefresh: () -> Unit,
    onSelectApp: (AppEntry) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }

    val filtered = remember(apps, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) apps
        else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }
    val favApps = remember(filtered, favorites) {
        filtered.filter { favorites.contains(it.componentName) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = when (targetSlot) {
                        StageSlot.MAIN -> "Open in Main Window"
                        StageSlot.SIDE_1 -> "Add to Side Slot 1"
                        StageSlot.SIDE_2 -> "Add to Side Slot 2"
                        StageSlot.SIDE_3 -> "Add to Side Slot 3"
                        StageSlot.SIDE_4 -> "Add to Side Slot 4"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh app list",
                        tint = Color(0xFFB0B8C8),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search apps...") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (favApps.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Favorites",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFFD54F)
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        favApps.forEach { app ->
                            Column(
                                modifier = Modifier
                                    .width(64.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x22FFFFFF))
                                    .clickable { onSelectApp(app) }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                AppIconView(app = app, sizeDp = 36)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (isLoading && apps.isEmpty()) "Loading apps..." else "All Apps (${filtered.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9AA3B5)
                )
                Spacer(Modifier.height(4.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                ) {
                    items(filtered, key = { it.componentName }) { app ->
                        val isFav = favorites.contains(app.componentName)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectApp(app) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIconView(app = app, sizeDp = 34)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = app.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onToggleFavorite(app.componentName) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = if (isFav) "Unfavorite" else "Favorite",
                                    tint = if (isFav) Color(0xFFFFD54F) else Color(0xFF8A93A6),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun AppIconView(app: AppEntry, sizeDp: Int) {
    val icon = app.icon
    if (icon != null) {
        Image(
            bitmap = icon,
            contentDescription = app.label,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(10.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x33FFFFFF)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Apps,
                contentDescription = app.label,
                tint = Color(0xFFD0D5E0),
                modifier = Modifier.size((sizeDp * 0.6f).dp)
            )
        }
    }
}

/**
 * Computes aspect-locked rects for MAIN + up to 4 inactive side slots for all 4 rail positions.
 */
private fun computeSlotRects(
    railPosition: RailPosition,
    areaW: Float,
    areaH: Float,
    phoneAspect: Float,
    mainAspect: Float,
    sideCount: Int,
    gapPx: Float,
    edgePadPx: Float
): Map<StageSlot, SlotRect> {
    val count = sideCount.coerceIn(1, StageSlot.SIDE_SLOTS.size)
    return when (railPosition) {
        RailPosition.LEFT, RailPosition.RIGHT -> {
            val maxMainW = areaW * 0.74f
            val maxMainH = areaH * 0.88f
            val mainW: Float
            val mainH: Float
            if (maxMainW / mainAspect <= maxMainH) {
                mainW = maxMainW
                mainH = maxMainW / mainAspect
            } else {
                mainH = maxMainH
                mainW = maxMainH * mainAspect
            }
            val mainY = (areaH - mainH) / 2f
            val mainX = if (railPosition == RailPosition.LEFT) {
                areaW - mainW - edgePadPx
            } else {
                edgePadPx
            }

            val availSideW = (areaW - mainW - edgePadPx * 2f - gapPx).coerceAtLeast(120f)
            val maxSideH = ((areaH * 0.88f) - gapPx * (count - 1)) / count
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
            val railTotalH = sideH * count + gapPx * (count - 1)
            val railTopY = (areaH - railTotalH) / 2f

            buildMap {
                put(StageSlot.MAIN, SlotRect(mainX, mainY, mainW, mainH))
                StageSlot.SIDE_SLOTS.forEachIndexed { idx, slot ->
                    val clampedIdx = idx.coerceAtMost(count - 1)
                    put(
                        slot,
                        SlotRect(
                            x = sideX,
                            y = railTopY + clampedIdx * (sideH + gapPx),
                            width = sideW,
                            height = sideH
                        )
                    )
                }
            }
        }

        RailPosition.TOP, RailPosition.BOTTOM -> {
            val availSideW = (areaW - edgePadPx * 2f - gapPx * (count - 1)) / count
            val maxRailH = (areaH * 0.24f).coerceAtLeast(140f)
            val sideW: Float
            val sideH: Float
            if (availSideW / phoneAspect <= maxRailH) {
                sideW = availSideW
                sideH = availSideW / phoneAspect
            } else {
                sideH = maxRailH
                sideW = maxRailH * phoneAspect
            }
            val sidePairW = sideW * count + gapPx * (count - 1)
            val sideStartX = (areaW - sidePairW) / 2f
            val sideY = if (railPosition == RailPosition.TOP) {
                edgePadPx
            } else {
                areaH - sideH - edgePadPx
            }

            val maxMainH = (areaH - sideH - edgePadPx * 2f - gapPx).coerceAtLeast(240f)
            val maxMainW = areaW - edgePadPx * 2f
            val mainW: Float
            val mainH: Float
            if (maxMainW / mainAspect <= maxMainH) {
                mainW = maxMainW
                mainH = maxMainW / mainAspect
            } else {
                mainH = maxMainH
                mainW = maxMainH * mainAspect
            }
            val mainX = (areaW - mainW) / 2f
            val mainY = if (railPosition == RailPosition.TOP) {
                sideY + sideH + gapPx + ((maxMainH - mainH) / 2f)
            } else {
                edgePadPx + ((maxMainH - mainH) / 2f)
            }

            buildMap {
                put(StageSlot.MAIN, SlotRect(mainX, mainY, mainW, mainH))
                StageSlot.SIDE_SLOTS.forEachIndexed { idx, slot ->
                    val clampedIdx = idx.coerceAtMost(count - 1)
                    put(
                        slot,
                        SlotRect(
                            x = sideStartX + clampedIdx * (sideW + gapPx),
                            y = sideY,
                            width = sideW,
                            height = sideH
                        )
                    )
                }
            }
        }
    }
}
