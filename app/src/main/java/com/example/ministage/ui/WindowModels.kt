package com.example.ministage.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class AppShortcut(
    val label: String,
    val componentName: String
)

enum class LayoutPreset(val label: String) {
    CASCADE("Cascade"),
    GRID("2×2 Grid"),
    SIDE_BY_SIDE("Side by Side"),
    STAGE("Stage Rail")
}

/**
 * State for one mini-window slot hosted inside a Shizuku VirtualDisplay.
 *
 * Pre-tuned defaults fit 8 GB RAM devices nicely (logical resolution 720×1280 @ 240 dpi).
 */
@Stable
class MiniWindowState(
    val id: String,
    val label: String,
    val componentName: String,
    initialX: Float,
    initialY: Float,
    initialWidthPx: Float,
    initialHeightPx: Float,
    val displayWidth: Int = 720,
    val displayHeight: Int = 1280,
    val displayDpi: Int = 240
) {
    var x by mutableFloatStateOf(initialX)
    var y by mutableFloatStateOf(initialY)
    var widthPx by mutableFloatStateOf(initialWidthPx)
    var heightPx by mutableFloatStateOf(initialHeightPx)
    var displayId by mutableIntStateOf(-1)
    var zIndex by mutableFloatStateOf(0f)
    var isParked by mutableStateOf(false)
    var launched by mutableStateOf(false)
}

/**
 * Default quick-launch apps matching the device test (Chrome, NagramX/Telegram, X).
 */
val DefaultShortcuts = listOf(
    AppShortcut("Chrome", "com.android.chrome/com.google.android.apps.chrome.Main"),
    AppShortcut("NagramX", "fork.risin42.nagramx/org.telegram.messenger.AquaIcon"),
    AppShortcut("X", "com.twitter.android/.StartActivity")
)
