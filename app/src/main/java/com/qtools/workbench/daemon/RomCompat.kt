package com.qtools.workbench.daemon

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.os.Build

enum class RomFamily(val displayName: String) {
    ORIGINOS_FUNTOUCH("OriginOS / Funtouch OS"),
    HYPEROS_MIUI("HyperOS / MIUI"),
    COLOROS_OXYGENOS("ColorOS / OxygenOS / Realme UI"),
    ONE_UI("Samsung One UI"),
    AOSP_GENERIC("AOSP / Pixel / Generic")
}

data class FlagTier(
    val name: String,
    val flags: Int
)

/**
 * Auto-detects the device's OEM ROM and provides tailored VirtualDisplay,
 * launch, IME, and permission-guidance rules.
 */
object RomCompat {

    private const val FLAG_SUPPORTS_TOUCH = 1 shl 6
    private const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
    private const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    private const val FLAG_TRUSTED = 1 shl 10
    private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11

    val romFamily: RomFamily by lazy { detectRom() }

    private fun detectRom(): RomFamily {
        val mfg = Build.MANUFACTURER.lowercase()
        return when {
            getProp("ro.miui.ui.version.name").isNotEmpty() ||
                mfg.contains("xiaomi") || mfg.contains("redmi") || mfg.contains("poco") ->
                RomFamily.HYPEROS_MIUI

            getProp("ro.build.version.opporom").isNotEmpty() ||
                getProp("ro.oplus.os.version").isNotEmpty() ||
                mfg.contains("oppo") || mfg.contains("oneplus") || mfg.contains("realme") ->
                RomFamily.COLOROS_OXYGENOS

            getProp("ro.build.version.sem_platform_int").isNotEmpty() ||
                mfg.contains("samsung") ->
                RomFamily.ONE_UI

            getProp("ro.vivo.os.version").isNotEmpty() ||
                mfg.contains("vivo") || mfg.contains("iqoo") ->
                RomFamily.ORIGINOS_FUNTOUCH

            else -> RomFamily.AOSP_GENERIC
        }
    }

    /**
     * Ordered VirtualDisplay flag tiers from fullest capability to safest minimal fallback.
     * ColorOS / HyperOS sometimes reject OWN_DISPLAY_GROUP or TRUSTED under UID 2000.
     */
    fun flagTiersForRom(family: RomFamily = romFamily): List<FlagTier> {
        val base = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        val touch = base or FLAG_SUPPORTS_TOUCH or FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL
        val trustedNoGroup = touch or FLAG_TRUSTED
        val fullTrusted = trustedNoGroup or FLAG_OWN_DISPLAY_GROUP

        return when (family) {
            RomFamily.COLOROS_OXYGENOS -> listOf(
                FlagTier("TRUSTED_NO_GROUP", trustedNoGroup),
                FlagTier("FULL_TRUSTED", fullTrusted),
                FlagTier("TOUCH_BASIC", touch),
                FlagTier("MINIMAL", base)
            )
            RomFamily.HYPEROS_MIUI -> listOf(
                FlagTier("FULL_TRUSTED", fullTrusted),
                FlagTier("TRUSTED_NO_GROUP", trustedNoGroup),
                FlagTier("TOUCH_BASIC", touch),
                FlagTier("MINIMAL", base)
            )
            else -> listOf(
                FlagTier("FULL_TRUSTED", fullTrusted),
                FlagTier("TRUSTED_NO_GROUP", trustedNoGroup),
                FlagTier("TOUCH_BASIC", touch),
                FlagTier("MINIMAL", base)
            )
        }
    }

    fun touchPermissionHint(family: RomFamily = romFamily): String = when (family) {
        RomFamily.HYPEROS_MIUI ->
            "HyperOS/MIUI blocked touch injection. Enable 'USB debugging (Security settings)' in Developer Options."
        RomFamily.COLOROS_OXYGENOS ->
            "ColorOS/OxygenOS blocked touch injection. Enable 'Disable permission monitoring' in Developer Options."
        RomFamily.ONE_UI ->
            "One UI blocked touch injection. Re-start Shizuku via Wireless Debugging."
        else ->
            "${family.displayName} blocked touch injection (INJECT_EVENTS). Check Shizuku / Developer Options."
    }

    @SuppressLint("PrivateApi")
    private fun getProp(key: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        clazz.getMethod("get", String::class.java, String::class.java)
            .invoke(null, key, "") as? String ?: ""
    }.getOrDefault("")
}
