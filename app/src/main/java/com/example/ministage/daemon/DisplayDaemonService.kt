package com.example.ministage.daemon

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Process
import android.os.SystemClock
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
 * Key architecture choice (borrowed from OpalDesk):
 *   Each mini-window runs FULLSCREEN inside its own VirtualDisplay. That completely bypasses
 *   OEM freeform / RAM-gated multitasking restrictions (like OriginOS's 12 GB Workbench gate).
 */
class DisplayDaemonService : IDisplayDaemon.Stub() {

    private val displays = ConcurrentHashMap<Int, VirtualDisplay>()
    private val boostExecutor = Executors.newSingleThreadExecutor()

    private val displayManager: DisplayManager? by lazy {
        val sysCtx = getSystemContext() ?: return@lazy null
        // DisplayDaemonService runs as UID 2000 (com.android.shell).
        // Android enforces that createVirtualDisplay's packageName matches the calling UID,
        // so we must obtain DisplayManager from the "com.android.shell" package context
        // instead of the system context ("android").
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
            Log.e(TAG, "DisplayManager unavailable")
            return -1
        }
        val safeW = width.coerceIn(320, 4096)
        val safeH = height.coerceIn(320, 4096)
        val safeDpi = densityDpi.coerceIn(120, 640)

        // Flags mirror Android virtual display setups that support launching independent tasks.
        // PUBLIC (1<<0) | OWN_CONTENT_ONLY (1<<3) | SUPPORTS_TOUCH (1<<6) | ROTATES_WITH_CONTENT (1<<7)
        // | DESTROY_CONTENT_ON_REMOVAL (1<<8) | TRUSTED (1<<10) | OWN_DISPLAY_GROUP (1<<11)
        val trustedFlags =
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                FLAG_SUPPORTS_TOUCH or
                FLAG_ROTATES_WITH_CONTENT or
                FLAG_DESTROY_CONTENT_ON_REMOVAL or
                FLAG_TRUSTED or
                FLAG_OWN_DISPLAY_GROUP

        val fallbackFlags =
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY

        val vd = tryCreateDisplay(dm, name, safeW, safeH, safeDpi, surface, trustedFlags)
            ?: tryCreateDisplay(dm, name, safeW, safeH, safeDpi, surface, fallbackFlags)
            ?: return -1

        val id = vd.display.displayId
        displays[id] = vd
        Log.i(TAG, "Created VirtualDisplay id=$id (${safeW}x${safeH}@${safeDpi})")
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
        Log.w(TAG, "createVirtualDisplay failed with flags=0x${flags.toString(16)}: ${it.message}")
    }.getOrNull()

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, densityDpi: Int) {
        val vd = displays[displayId] ?: return
        runCatching {
            vd.resize(
                width.coerceIn(320, 4096),
                height.coerceIn(320, 4096),
                densityDpi.coerceIn(120, 640)
            )
        }.onFailure {
            Log.e(TAG, "resizeVirtualDisplay failed for id=$displayId", it)
        }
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
        return runCatching {
            val process = ProcessBuilder(
                "am", "start",
                "--display", displayId.toString(),
                "--windowingMode", "1", // Fullscreen INSIDE the virtual display
                "--activity-reorder-to-front",
                "-n", componentName
            ).redirectErrorStream(true).start()
            val out = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            Log.i(TAG, "launchOnDisplay($displayId, $componentName) exit=$exit out=$out")
            exit == 0
        }.onFailure {
            Log.e(TAG, "launchOnDisplay failed", it)
        }.getOrDefault(false)
    }

    override fun injectMotion(displayId: Int, event: MotionEvent): Boolean {
        val copy = MotionEvent.obtain(event)
        return try {
            if (copy.source == InputDevice.SOURCE_UNKNOWN) {
                copy.source = InputDevice.SOURCE_TOUCHSCREEN
            }
            setDisplayId(copy, displayId)
            // Always use ASYNC (0) so heavy renderers like Chrome never block the input queue
            // on ACTION_DOWN while high-rate ACTION_MOVE events are arriving.
            injectInputEvent(copy, INJECT_INPUT_EVENT_MODE_ASYNC)
        } catch (t: Throwable) {
            if (event.actionMasked != MotionEvent.ACTION_MOVE) {
                Log.w(TAG, "injectMotion($displayId, action=${event.actionMasked}) failed: ${t.message}")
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
            runCatching {
                // Evict only cached/empty background processes to free RAM on 8 GB devices.
                ProcessBuilder("am", "kill-all").start().waitFor()
                for (pkg in pkgs) {
                    ProcessBuilder("am", "set-standby-bucket", pkg, "active").start().waitFor()
                }
            }.onFailure {
                Log.w(TAG, "boostSession failed: ${it.message}")
            }
        }
    }

    override fun getUid(): Int = Process.myUid()

    override fun destroy() {
        boostExecutor.shutdownNow()
        displays.values.forEach { vd -> runCatching { vd.release() } }
        displays.clear()
        exitProcess(0)
    }

    // --- Hidden-API reflection helpers (isolated here like OpalDesk's platform/ layer) ---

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
            // Android 14+ moved injectInputEvent to InputManagerGlobal; fall back to InputManager.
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
        private const val TAG = "MiniStageDaemon"
        private const val SHELL_PACKAGE = "com.android.shell"

        // Hidden DisplayManager VirtualDisplay flags
        private const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        private const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
        private const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        private const val FLAG_TRUSTED = 1 shl 10
        private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11

        // InputManager injection modes
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT = 1
    }
}
