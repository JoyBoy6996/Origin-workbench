package com.qtools.workbench.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

data class AppEntry(
    val label: String,
    val packageName: String,
    val componentName: String,
    val icon: ImageBitmap? = null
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
