package com.example.ministage.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class AppShortcut(
    val label: String,
    val packageName: String,
    val componentName: String
)

/**
 * Where the 2 inactive preview cards are docked relative to the main interactive window.
 */
enum class RailPosition(val label: String) {
    LEFT("Left"),
    RIGHT("Right"),
    TOP("Top"),
    BOTTOM("Bottom")
}

/**
 * The 3 fixed slots of the Stage Workbench interface:
 * - [MAIN]: large interactive window
 * - [SIDE_TOP]: first inactive angled preview card
 * - [SIDE_BOTTOM]: second inactive angled preview card
 */
enum class StageSlot {
    MAIN,
    SIDE_TOP,
    SIDE_BOTTOM;

    val isSide: Boolean get() = this != MAIN
}

/**
 * Live state for one app hosted inside a Shizuku VirtualDisplay.
 *
 * Logical resolution defaults (720x1280 @ 240 dpi) keep 3 simultaneous displays
 * responsive on 8 GB RAM devices.
 */
@Stable
class MiniWindowState(
    val id: String,
    val label: String,
    val packageName: String,
    val componentName: String,
    initialSlot: StageSlot,
    val displayWidth: Int = 720,
    val displayHeight: Int = 1280,
    val displayDpi: Int = 240
) {
    var slot by mutableStateOf(initialSlot)
    var displayId by mutableIntStateOf(-1)
    var launched by mutableStateOf(false)
}

/**
 * Quick-launch shortcuts pinned at the top of the app picker.
 */
val DefaultShortcuts = listOf(
    AppShortcut(
        label = "Chrome",
        packageName = "com.android.chrome",
        componentName = "com.android.chrome/com.google.android.apps.chrome.Main"
    ),
    AppShortcut(
        label = "NagramX",
        packageName = "fork.risin42.nagramx",
        componentName = "fork.risin42.nagramx/org.telegram.messenger.AquaIcon"
    ),
    AppShortcut(
        label = "X",
        packageName = "com.twitter.android",
        componentName = "com.twitter.android/.StartActivity"
    )
)
