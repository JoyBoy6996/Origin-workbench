package com.example.ministage.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.example.ministage.daemon.IDisplayDaemon
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

data class SlotRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
)

/**
 * Renders one persistent VirtualDisplay window and animates seamlessly between
 * the MAIN stage (flat, interactive) and the 2 inactive SIDE cards
 * (3D tilt matched to [railPosition], tap-to-swap, swipe-outward-to-remove).
 *
 * Always wrapped in `key(window.id)` by the caller so the TextureView and Surface
 * stay alive across swaps and rail-position changes with zero reload.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun StageWindowCard(
    window: MiniWindowState,
    targetRect: SlotRect,
    railPosition: RailPosition,
    imeShiftYProvider: () -> Float,
    daemon: IDisplayDaemon?,
    onSwapToMain: () -> Unit,
    onRemove: () -> Unit,
    onReplace: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val isMain = window.slot == StageSlot.MAIN
    val surfaceHolder = remember(window.id) { arrayOfNulls<Surface>(1) }
    var showMainActions by remember(window.id) { mutableStateOf(false) }
    var swipeOffsetX by remember(window.id) { mutableFloatStateOf(0f) }
    var swipeOffsetY by remember(window.id) { mutableFloatStateOf(0f) }

    // Dedicated single-thread FIFO executor at URGENT_DISPLAY priority so Binder IPC
    // never stalls Compose frames and MotionEvents arrive in strict order without jitter.
    val inputExecutor = remember(window.id) {
        Executors.newSingleThreadExecutor { runnable ->
            Thread {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
                runnable.run()
            }.apply {
                name = "MiniStage-Input-${window.label}"
                isDaemon = true
            }
        }
    }
    val touchMatrix = remember(window.id) { Matrix() }

    val targetTiltY = when {
        isMain -> 0f
        railPosition == RailPosition.LEFT -> 22f
        railPosition == RailPosition.RIGHT -> -22f
        else -> 0f
    }
    val targetTiltX = when {
        isMain -> 0f
        railPosition == RailPosition.TOP -> -18f
        railPosition == RailPosition.BOTTOM -> 18f
        else -> 0f
    }

    // Smooth slot transition animations.
    // Note: swipe offsets & IME shift are read directly inside offset{} so both
    // side swipes and keyboard opening track 1:1 with zero animation lag or recomposition.
    val animSpec = tween<Float>(durationMillis = 240, easing = FastOutSlowInEasing)
    val animX by animateFloatAsState(targetRect.x, animSpec, label = "winX")
    val animY by animateFloatAsState(targetRect.y, animSpec, label = "winY")
    val animW by animateFloatAsState(targetRect.width, animSpec, label = "winW")
    val animH by animateFloatAsState(targetRect.height, animSpec, label = "winH")
    val animTiltY by animateFloatAsState(targetTiltY, animSpec, label = "winTiltY")
    val animTiltX by animateFloatAsState(targetTiltX, animSpec, label = "winTiltX")
    val animCorner by animateFloatAsState(if (isMain) 26f else 18f, animSpec, label = "winCorner")

    val appIconBitmap = remember(window.packageName) {
        runCatching {
            val d: Drawable = context.packageManager.getApplicationIcon(window.packageName)
            drawableToBitmap(d, 72)
        }.getOrNull()
    }

    DisposableEffect(window.id, daemon) {
        onDispose {
            inputExecutor.shutdownNow()
            if (window.displayId >= 0) {
                runCatching { daemon?.releaseVirtualDisplay(window.displayId) }
                window.displayId = -1
            }
            surfaceHolder[0]?.release()
            surfaceHolder[0] = null
        }
    }

    val swipeDistance = if (railPosition == RailPosition.LEFT || railPosition == RailPosition.RIGHT) {
        abs(swipeOffsetX)
    } else {
        abs(swipeOffsetY)
    }
    val shape = RoundedCornerShape(animCorner.dp)

    Box(
        modifier = Modifier
            .offset {
                val imeY = if (isMain) imeShiftYProvider() else 0f
                IntOffset(
                    (animX + swipeOffsetX).roundToInt(),
                    (animY + imeY + swipeOffsetY).roundToInt()
                )
            }
            .zIndex(if (isMain) 10f else 2f)
            .width(with(density) { animW.toDp() })
            .height(with(density) { animH.toDp() })
            .graphicsLayer {
                rotationY = animTiltY
                rotationX = animTiltX
                cameraDistance = 14f * density.density
                alpha = (1f - (swipeDistance / 260f)).coerceIn(0.25f, 1f)
            }
            .shadow(if (isMain) 22.dp else 10.dp, shape)
            .clip(shape)
            .background(Color(0xFF14171E))
            .border(
                width = if (isMain) 1.dp else 0.75.dp,
                color = if (isMain) Color(0x44FFFFFF) else Color(0x33FFFFFF),
                shape = shape
            )
    ) {
        // Persistent TextureView bound to this window's VirtualDisplay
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
                        // Only forward direct touches when this window is in the MAIN stage.
                        if (window.slot != StageSlot.MAIN) return@setOnTouchListener false
                        val d = daemon ?: return@setOnTouchListener false
                        val id = window.displayId
                        if (id < 0 || v.width <= 0 || v.height <= 0) {
                            return@setOnTouchListener false
                        }
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                                if (showMainActions) showMainActions = false
                                // Unbuffered dispatch avoids vsync batching so Chrome micro-swipes register cleanly.
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    v.requestUnbufferedDispatch(event)
                                }
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                v.parent?.requestDisallowInterceptTouchEvent(false)
                            }
                        }
                        val scaleX = window.displayWidth.toFloat() / v.width.toFloat()
                        val scaleY = window.displayHeight.toFloat() / v.height.toFloat()
                        val mapped = MotionEvent.obtain(event)
                        touchMatrix.setScale(scaleX, scaleY)
                        mapped.transform(touchMatrix)
                        if (mapped.source == InputDevice.SOURCE_UNKNOWN) {
                            mapped.source = InputDevice.SOURCE_TOUCHSCREEN
                        }
                        if (!inputExecutor.isShutdown) {
                            try {
                                inputExecutor.execute {
                                    try {
                                        d.injectMotion(id, mapped)
                                    } catch (_: Throwable) {
                                    } finally {
                                        mapped.recycle()
                                    }
                                }
                            } catch (_: Throwable) {
                                mapped.recycle()
                            }
                        } else {
                            mapped.recycle()
                        }
                        true
                    }
                }
            }
        )

        if (window.displayId < 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xDD14171E)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (daemon == null) "Waiting..." else "Loading...",
                    color = Color(0xFFAAB3C5),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (isMain) {
            // Compact centered top pill handle (leaves app top-left / top-right corners tappable)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(96.dp)
                    .height(24.dp)
                    .clickable { showMainActions = !showMainActions },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color(0xAAFFFFFF))
                )
            }

            AnimatedVisibility(
                visible = showMainActions,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 26.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xE61F2430))
                        .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = {
                            val d = daemon ?: return@IconButton
                            val id = window.displayId
                            if (id >= 0) {
                                val now = SystemClock.uptimeMillis()
                                runCatching {
                                    d.injectKey(id, KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0))
                                    d.injectKey(id, KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))
                                }
                            }
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            showMainActions = false
                            onReplace()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SwapHoriz,
                            contentDescription = "Replace",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            showMainActions = false
                            onRemove()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color(0xFFFF8A80),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Subtle bottom-right curved corner handle
            Canvas(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(34.dp)
                    .padding(3.dp)
            ) {
                drawArc(
                    color = Color(0x99FFFFFF),
                    startAngle = 0f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(0f, 0f),
                    size = Size(size.width, size.height),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        } else {
            // Side card gesture overlay: Tap -> Swap with MAIN, Swipe outward -> Remove
            val dragModifier = when (railPosition) {
                RailPosition.LEFT -> Modifier.pointerInput(window.id, railPosition) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (swipeOffsetX < -90f) {
                                swipeOffsetX = 0f
                                onRemove()
                            } else {
                                swipeOffsetX = 0f
                            }
                        },
                        onDragCancel = { swipeOffsetX = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            swipeOffsetX = (swipeOffsetX + dragAmount).coerceIn(-220f, 16f)
                        }
                    )
                }

                RailPosition.RIGHT -> Modifier.pointerInput(window.id, railPosition) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (swipeOffsetX > 90f) {
                                swipeOffsetX = 0f
                                onRemove()
                            } else {
                                swipeOffsetX = 0f
                            }
                        },
                        onDragCancel = { swipeOffsetX = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            swipeOffsetX = (swipeOffsetX + dragAmount).coerceIn(-16f, 220f)
                        }
                    )
                }

                RailPosition.TOP -> Modifier.pointerInput(window.id, railPosition) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (swipeOffsetY < -80f) {
                                swipeOffsetY = 0f
                                onRemove()
                            } else {
                                swipeOffsetY = 0f
                            }
                        },
                        onDragCancel = { swipeOffsetY = 0f },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            swipeOffsetY = (swipeOffsetY + dragAmount).coerceIn(-220f, 16f)
                        }
                    )
                }

                RailPosition.BOTTOM -> Modifier.pointerInput(window.id, railPosition) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (swipeOffsetY > 80f) {
                                swipeOffsetY = 0f
                                onRemove()
                            } else {
                                swipeOffsetY = 0f
                            }
                        },
                        onDragCancel = { swipeOffsetY = 0f },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            swipeOffsetY = (swipeOffsetY + dragAmount).coerceIn(-16f, 220f)
                        }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(window.id) {
                        detectTapGestures(onTap = { onSwapToMain() })
                    }
                    .then(dragModifier)
            )

            if (appIconBitmap != null) {
                Image(
                    bitmap = appIconBitmap.asImageBitmap(),
                    contentDescription = window.label,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .border(1.dp, Color(0x99FFFFFF), CircleShape)
                )
            }
        }
    }
}

/**
 * Frosted glass '+' empty slot card tilted to match [railPosition].
 */
@Composable
fun EmptyStageSlotCard(
    rect: SlotRect,
    isMain: Boolean,
    railPosition: RailPosition,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val density = LocalDensity.current
    val corner = if (isMain) 26.dp else 18.dp
    val shape = RoundedCornerShape(corner)
    val tiltY = when {
        isMain -> 0f
        railPosition == RailPosition.LEFT -> 22f
        railPosition == RailPosition.RIGHT -> -22f
        else -> 0f
    }
    val tiltX = when {
        isMain -> 0f
        railPosition == RailPosition.TOP -> -18f
        railPosition == RailPosition.BOTTOM -> 18f
        else -> 0f
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(rect.x.roundToInt(), rect.y.roundToInt()) }
            .zIndex(1f)
            .width(with(density) { rect.width.toDp() })
            .height(with(density) { rect.height.toDp() })
            .graphicsLayer {
                rotationY = tiltY
                rotationX = tiltX
                cameraDistance = 14f * density.density
            }
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0x52FFFFFF),
                        Color(0x2BFFFFFF),
                        Color(0x1EFFFFFF)
                    )
                )
            )
            .border(1.dp, Color(0x40FFFFFF), shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = "Add app",
            tint = if (enabled) Color(0xF0FFFFFF) else Color(0x66FFFFFF),
            modifier = Modifier.size(if (isMain) 44.dp else 28.dp)
        )
    }
}

private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
}
