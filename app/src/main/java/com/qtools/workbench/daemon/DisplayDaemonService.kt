package com.qtools.workbench.daemon

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's UID 2000 (shell) process via Shizuku.bindUserService().
 *
 * Adapts VirtualDisplay flags, launch mode, IME display policy, and input injection
 * automatically based on [RomCompat.romFamily].
 */
class DisplayDaemonService : IDisplayDaemon.Stub() {

    private val displays = ConcurrentHashMap<Int, VirtualDisplay>()
    private val displaySizes = ConcurrentHashMap<Int, Pair<Int, Int>>()
    private val boostExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var activeFlagTierName: String = "none"

    @Volatile
    private var lastErrorMessage: String = ""

    private val displayManager: DisplayManager? by lazy {
        val sysCtx = getSystemContext() ?: return@lazy null
        // UID 2000 (com.android.shell) must pass its own package context for VirtualDisplay.
        val shellCtx = runCatching {
            sysCtx.createPackageContext(SHELL_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
        }.onFailure {
            Log.w(TAG, "createPackageContext($SHELL_PACKAGE) failed: ${it.message}")
        }.getOrElse { sysCtx }
        shellCtx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    }

    override fun createVirtualDisplay(
        name: String,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?
    ): Int {
        val dm = displayManager ?: run {
            lastErrorMessage = "DisplayManager unavailable"
            Log.e(TAG, lastErrorMessage)
            return -1
        }
        val safeW = width.coerceIn(320, 4096)
        val safeH = height.coerceIn(320, 4096)
        val safeDpi = densityDpi.coerceIn(120, 640)

        var created: VirtualDisplay? = null
        for (tier in RomCompat.flagTiersForRom()) {
            val vd = tryCreateDisplay(dm, name, safeW, safeH, safeDpi, surface, tier.flags)
            if (vd != null) {
                created = vd
                activeFlagTierName = tier.name
                break
            }
        }
        val vd = created ?: run {
            lastErrorMessage = "All VirtualDisplay flag tiers failed on ${RomCompat.romFamily.displayName}"
            return -1
        }

        val id = vd.display.displayId
        displays[id] = vd
        displaySizes[id] = safeW to safeH
        applyFallbackImePolicy(id)
        Log.i(TAG, "Created VirtualDisplay id=$id (${safeW}x${safeH}@${safeDpi}) tier=$activeFlagTierName rom=${RomCompat.romFamily}")
        return id
    }

    private fun tryCreateDisplay(
        dm: DisplayManager,
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface?,
        flags: Int
    ): VirtualDisplay? = runCatching {
        dm.createVirtualDisplay(name, width, height, dpi, surface, flags)
    }.onFailure {
        Log.w(TAG, "createVirtualDisplay failed flags=0x${flags.toString(16)}: ${it.message}")
    }.getOrNull()

    /**
     * Ensures soft keyboards open on the main screen (display 0) rather than
     * shrinking inside the VirtualDisplay on One UI / ColorOS / HyperOS.
     */
    private fun applyFallbackImePolicy(displayId: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val appliedViaBinder = runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java).invoke(null, "window") as? IBinder
                ?: return@runCatching false
            val stub = Class.forName("android.view.IWindowManager\$Stub")
            val wm = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder) ?: return@runCatching false
            // DISPLAY_IME_POLICY_FALLBACK_DISPLAY = 1
            wm.javaClass.getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(wm, displayId, DISPLAY_IME_POLICY_FALLBACK_DISPLAY)
            true
        }.getOrDefault(false)

        if (!appliedViaBinder) {
            runCatching {
                ProcessBuilder("wm", "set-ime-policy", displayId.toString(), "1").start().waitFor()
            }
        }
    }

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, densityDpi: Int) {
        val vd = displays[displayId] ?: return
        val safeW = width.coerceIn(320, 4096)
        val safeH = height.coerceIn(320, 4096)
        val safeDpi = densityDpi.coerceIn(120, 640)
        runCatching {
            vd.resize(safeW, safeH, safeDpi)
            displaySizes[displayId] = safeW to safeH
        }.onFailure {
            Log.e(TAG, "resizeVirtualDisplay failed for id=$displayId", it)
        }
    }

    override fun isDisplayLandscape(displayId: Int): Boolean {
        val vd = displays[displayId] ?: return false
        val (w, h) = displaySizes[displayId] ?: return false
        val bufferIsLandscape = w > h
        val rot = runCatching { vd.display.rotation }.getOrDefault(Surface.ROTATION_0)
        val rotated90 = (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270)
        return bufferIsLandscape xor rotated90
    }

    override fun setVirtualDisplaySurface(displayId: Int, surface: Surface?) {
        val vd = displays[displayId] ?: return
        runCatching {
            vd.surface = surface
        }.onFailure {
            Log.e(TAG, "setVirtualDisplaySurface failed for id=$displayId", it)
        }
    }

    override fun releaseVirtualDisplay(displayId: Int) {
        displaySizes.remove(displayId)
        displays.remove(displayId)?.let { vd ->
            runCatching { vd.release() }
            Log.i(TAG, "Released VirtualDisplay id=$displayId")
        }
    }

    override fun launchOnDisplay(displayId: Int, componentName: String): Boolean {
        if (!displays.containsKey(displayId)) {
            Log.w(TAG, "launchOnDisplay: unknown displayId=$displayId")
            return false
        }
        // Primary: fullscreen inside the VirtualDisplay.
        if (runAmStart(displayId, componentName, useWindowingMode = true)) {
            return true
        }
        // Fallback for ROMs (e.g. certain ColorOS/HyperOS/One UI builds) that reject --windowingMode 1.
        Log.w(TAG, "Retrying launchOnDisplay without --windowingMode for $componentName")
        return runAmStart(displayId, componentName, useWindowingMode = false)
    }

    private fun runAmStart(displayId: Int, componentName: String, useWindowingMode: Boolean): Boolean {
        return runCatching {
            val args = mutableListOf(
                "am", "start",
                "--display", displayId.toString()
            )
            if (useWindowingMode) {
                args.add("--windowingMode")
                args.add("1")
            }
            args.addAll(listOf("--activity-reorder-to-front", "-n", componentName))
            val process = ProcessBuilder(args).redirectErrorStream(true).start()
            val out = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            Log.i(TAG, "launchOnDisplay($displayId, $componentName, winMode=$useWindowingMode) exit=$exit out=$out")
            exit == 0 && !out.contains("Error:", ignoreCase = true)
        }.onFailure {
            Log.e(TAG, "runAmStart failed", it)
        }.getOrDefault(false)
    }

    override fun injectMotion(displayId: Int, event: MotionEvent): Boolean {
        val copy = MotionEvent.obtain(event)
        return try {
            if (copy.source == InputDevice.SOURCE_UNKNOWN) {
                copy.source = InputDevice.SOURCE_TOUCHSCREEN
            }
            setDisplayId(copy, displayId)
            val ok = injectInputEvent(copy, INJECT_INPUT_EVENT_MODE_ASYNC)
            if (ok && lastErrorMessage.isNotEmpty()) {
                lastErrorMessage = ""
            }
            ok
        } catch (t: Throwable) {
            val cause = (t.cause ?: t)
            if (cause is SecurityException) {
                lastErrorMessage = RomCompat.touchPermissionHint()
            }
            if (event.actionMasked != MotionEvent.ACTION_MOVE) {
                Log.w(TAG, "injectMotion($displayId, action=${event.actionMasked}) failed: ${cause.message}")
            }
            false
        } finally {
            copy.recycle()
        }
    }

    override fun injectKey(displayId: Int, event: KeyEvent): Boolean {
        val copy = KeyEvent(event)
        return try {
            setDisplayId(copy, displayId)
            injectInputEvent(copy, INJECT_INPUT_EVENT_MODE_ASYNC)
        } catch (t: Throwable) {
            Log.w(TAG, "injectKey($displayId) failed: ${t.message}")
            false
        }
    }

    override fun boostSession(packages: Array<out String>?) {
        val pkgs = packages?.filter { it.isNotBlank() }?.distinct().orEmpty()
        if (boostExecutor.isShutdown) return
        boostExecutor.execute {
            runCatching { ProcessBuilder("am", "kill-all").start().waitFor() }
            for (pkg in pkgs) {
                runCatching {
                    ProcessBuilder("am", "set-standby-bucket", pkg, "active").start().waitFor()
                }
            }
        }
    }

    override fun getDiagnostics(): String {
        return buildString {
            appendLine("ROM: ${RomCompat.romFamily.displayName}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("Daemon UID: ${Process.myUid()}")
            appendLine("Display Flag Tier: $activeFlagTierName")
            appendLine("Active VirtualDisplays: ${displays.keys.sorted()}")
            if (lastErrorMessage.isNotEmpty()) {
                appendLine("Last Error: $lastErrorMessage")
            }
        }.trim()
    }

    override fun getLastError(): String = lastErrorMessage

    override fun getUid(): Int = Process.myUid()

    override fun destroy() {
        boostExecutor.shutdownNow()
        displays.values.forEach { vd -> runCatching { vd.release() } }
        displays.clear()
        exitProcess(0)
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun getSystemContext(): Context? = runCatching {
        val atClass = Class.forName("android.app.ActivityThread")
        val current = atClass.getMethod("currentActivityThread").invoke(null)
            ?: atClass.getMethod("systemMain").invoke(null)
        atClass.getMethod("getSystemContext").invoke(current) as? Context
    }.onFailure {
        Log.e(TAG, "getSystemContext failed", it)
    }.getOrNull()

    private val setDisplayIdMethod: Method? by lazy {
        runCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    private fun setDisplayId(event: InputEvent, displayId: Int) {
        setDisplayIdMethod?.invoke(event, displayId)
    }

    private val inputManagerInstanceAndMethod: Pair<Any, Method>? by lazy {
        runCatching {
            val clazz = runCatching {
                Class.forName("android.hardware.input.InputManagerGlobal")
            }.getOrElse {
                Class.forName("android.hardware.input.InputManager")
            }
            val instance = clazz.getMethod("getInstance").invoke(null) ?: return@runCatching null
            val method = clazz.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType
            )
            instance to method
        }.onFailure {
            Log.e(TAG, "Failed to resolve injectInputEvent", it)
        }.getOrNull()
    }

    private fun injectInputEvent(event: InputEvent, mode: Int): Boolean {
        val (instance, method) = inputManagerInstanceAndMethod ?: return false
        return method.invoke(instance, event, mode) as? Boolean ?: false
    }

    companion object {
        private const val TAG = "WorkbenchDaemon"
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val DISPLAY_IME_POLICY_FALLBACK_DISPLAY = 1
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
    }
}
