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
 * Where the inactive preview cards are docked relative to the main interactive window.
 */
enum class RailPosition(val label: String) {
    LEFT("Left"),
    RIGHT("Right"),
    TOP("Top"),
    BOTTOM("Bottom")
}

/**
 * 5 slots: 1 interactive MAIN window + up to 4 inactive SIDE preview cards.
 */
enum class StageSlot {
    MAIN,
    SIDE_1,
    SIDE_2,
    SIDE_3,
    SIDE_4;

    val isSide: Boolean get() = this != MAIN

    companion object {
        val SIDE_SLOTS = listOf(SIDE_1, SIDE_2, SIDE_3, SIDE_4)
    }
}

/**
 * Live state for one app hosted inside a Shizuku VirtualDisplay.
 *
 * [baseDisplayWidth] and [baseDisplayHeight] store the portrait dimensions; when [isLandscape]
 * becomes true, the VirtualDisplay swaps to [baseDisplayHeight] x [baseDisplayWidth] to preserve
 * the exact same screen aspect ratio.
 */
@Stable
class MiniWindowState(
    val id: String,
    val label: String,
    val packageName: String,
    val componentName: String,
    initialSlot: StageSlot,
    val baseDisplayWidth: Int = 720,
    val baseDisplayHeight: Int = 1280,
    val displayDpi: Int = 240
) {
    var slot by mutableStateOf(initialSlot)
    var displayId by mutableIntStateOf(-1)
    var launched by mutableStateOf(false)
    var isLandscape by mutableStateOf(false)

    val activeDisplayWidth: Int
        get() = if (isLandscape) baseDisplayHeight else baseDisplayWidth

    val activeDisplayHeight: Int
        get() = if (isLandscape) baseDisplayWidth else baseDisplayHeight
}
