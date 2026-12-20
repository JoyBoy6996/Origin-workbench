package com.example.ministage.ui

import android.annotation.SuppressLint
import android.graphics.SurfaceTexture
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.example.ministage.daemon.IDisplayDaemon
import kotlin.math.roundToInt

/**
 * Floating mini-window frame hosting a TextureView backed by a VirtualDisplay.
 *
 * Performance rule (same optimization as OpalDesk):
 *   Dragging the title bar ONLY updates Compose offset (x, y).
 *   VirtualDisplay.resize() is only called when the user finishes resizing.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun VirtualWindowHost(
    window: MiniWindowState,
    daemon: IDisplayDaemon?,
    isFocused: Boolean,
    onFocus: () -> Unit,
    onPark: () -> Unit,
    onClose: () -> Unit
) {
    val density = LocalDensity.current
    val shape = RoundedCornerShape(16.dp)
    val surfaceHolder = remember(window.id) { arrayOfNulls<Surface>(1) }

    DisposableEffect(window.id, daemon) {
        onDispose {
            if (window.displayId >= 0) {
                runCatching { daemon?.releaseVirtualDisplay(window.displayId) }
                window.displayId = -1
            }
            surfaceHolder[0]?.release()
            surfaceHolder[0] = null
        }
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(window.x.roundToInt(), window.y.roundToInt()) }
            .zIndex(window.zIndex)
            .width(with(density) { window.widthPx.toDp() })
            .height(with(density) { window.heightPx.toDp() })
            .shadow(if (isFocused) 18.dp else 8.dp, shape)
            .clip(shape)
            .background(Color(0xFF16181D))
            .border(
                width = if (isFocused) 1.5.dp else 1.dp,
                color = if (isFocused) MaterialTheme.colorScheme.primary else Color(0xFF343A46),
                shape = shape
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Draggable Title Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(if (isFocused) Color(0xFF232834) else Color(0xFF1C2029))
                    .pointerInput(window.id) {
                        detectDragGestures(
                            onDragStart = { onFocus() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                window.x += dragAmount.x
                                window.y = (window.y + dragAmount.y).coerceAtLeast(0f)
                            }
                        )
                    }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = window.label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            onFocus()
                            val d = daemon ?: return@IconButton
                            val id = window.displayId
                            if (id >= 0) {
                                val now = android.os.SystemClock.uptimeMillis()
                                runCatching {
                                    d.injectKey(id, KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0))
                                    d.injectKey(id, KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))
                                }
                            }
                        },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color(0xFFD0D5E0),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    IconButton(onClick = onPark, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Default.Minimize,
                            contentDescription = "Park",
                            tint = Color(0xFFD0D5E0),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color(0xFFFF8A80),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // VirtualDisplay Surface
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            isOpaque = true
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    st: SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) {
                                    st.setDefaultBufferSize(window.displayWidth, window.displayHeight)
                                    val surface = Surface(st)
                                    surfaceHolder[0] = surface
                                    val d = daemon ?: return
                                    if (window.displayId < 0) {
                                        val id = runCatching {
                                            d.createVirtualDisplay(
                                                "MiniStage-${window.label}",
                                                window.displayWidth,
                                                window.displayHeight,
                                                window.displayDpi,
                                                surface
                                            )
                                        }.getOrDefault(-1)
                                        window.displayId = id
                                        if (id >= 0 && !window.launched) {
                                            window.launched = true
                                            runCatching { d.launchOnDisplay(id, window.componentName) }
                                        }
                                    } else {
                                        runCatching { d.setVirtualDisplaySurface(window.displayId, surface) }
                                    }
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    st: SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) {
                                    // Keep buffer locked to logical display size for crisp scaling.
                                    st.setDefaultBufferSize(window.displayWidth, window.displayHeight)
                                }

                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    if (window.displayId >= 0) {
                                        runCatching { daemon?.setVirtualDisplaySurface(window.displayId, null) }
                                    }
                                    surfaceHolder[0]?.release()
                                    surfaceHolder[0] = null
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                            }

                            setOnTouchListener { v, event ->
                                onFocus()
                                val d = daemon ?: return@setOnTouchListener false
                                val id = window.displayId
                                if (id < 0 || v.width <= 0 || v.height <= 0) {
                                    return@setOnTouchListener false
                                }
                                // Map view coordinates -> VirtualDisplay coordinates
                                val scaleX = window.displayWidth.toFloat() / v.width.toFloat()
                                val scaleY = window.displayHeight.toFloat() / v.height.toFloat()
                                val mapped = MotionEvent.obtain(event)
                                val matrix = android.graphics.Matrix().apply {
                                    setScale(scaleX, scaleY)
                                }
                                mapped.transform(matrix)
                                val ok = runCatching { d.injectMotion(id, mapped) }.getOrDefault(false)
                                mapped.recycle()
                                ok
                            }
                        }
                    }
                )

                if (window.displayId < 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xCC16181D)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (daemon == null) "Waiting for Shizuku daemon..." else "Starting display...",
                            color = Color(0xFFB0B8C8),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // Corner resize handle (resizes Compose frame live; keeps VirtualDisplay resize optional)
                ComposeSurface(
                    color = Color(0x99232834),
                    shape = RoundedCornerShape(topStart = 8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(26.dp)
                        .pointerInput(window.id) {
                            detectDragGestures(
                                onDragStart = { onFocus() },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    window.widthPx = (window.widthPx + dragAmount.x).coerceAtLeast(300f)
                                    window.heightPx = (window.heightPx + dragAmount.y).coerceAtLeast(420f)
                                }
                            )
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.OpenInFull,
                            contentDescription = "Resize",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}
