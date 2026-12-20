package com.qtools.workbench.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Caches installed launcher apps (with pre-decoded ImageBitmap icons) on first startup
 * and persists user favorites in SharedPreferences for instant app selection.
 */
class AppCatalog(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val _favorites = MutableStateFlow<Set<String>>(loadFavorites())
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    suspend fun preloadIfNeeded(forceRefresh: Boolean = false) {
        if (!forceRefresh && _apps.value.isNotEmpty()) return

        // Emit cached metadata immediately if available while icons decode in background.
        if (!forceRefresh && _apps.value.isEmpty()) {
            val cached = readCachedMetadata()
            if (cached.isNotEmpty()) {
                _apps.value = cached
            }
        }

        _isLoading.value = true
        val loaded = withContext(Dispatchers.IO) {
            queryInstalledAppsWithIcons()
        }
        _apps.value = loaded
        _isLoading.value = false
        saveCachedMetadata(loaded)
    }

    fun toggleFavorite(componentName: String) {
        val updated = _favorites.value.toMutableSet()
        if (!updated.add(componentName)) {
            updated.remove(componentName)
        }
        _favorites.value = updated
        prefs.edit().putStringSet(KEY_FAVORITES, updated).apply()
    }

    fun isFavorite(componentName: String): Boolean = _favorites.value.contains(componentName)

    private fun loadFavorites(): Set<String> {
        if (!prefs.contains(KEY_FAVORITES)) {
            // Seed default favorites on first launch; user can star/unstar freely afterwards.
            val defaults = setOf(
                "com.android.chrome/com.google.android.apps.chrome.Main",
                "fork.risin42.nagramx/org.telegram.messenger.AquaIcon",
                "com.twitter.android/.StartActivity"
            )
            prefs.edit().putStringSet(KEY_FAVORITES, defaults).apply()
            return defaults
        }
        return prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()
    }

    private fun queryInstalledAppsWithIcons(): List<AppEntry> {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val selfPkg = appContext.packageName
        return pm.queryIntentActivities(intent, 0)
            .mapNotNull { info ->
                val ai = info.activityInfo ?: return@mapNotNull null
                if (ai.packageName == selfPkg) return@mapNotNull null
                val component = "${ai.packageName}/${ai.name}"
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(ai.packageName)
                val iconBitmap = runCatching {
                    drawableToImageBitmap(info.loadIcon(pm), ICON_SIZE_PX)
                }.getOrNull()
                AppEntry(
                    label = label,
                    packageName = ai.packageName,
                    componentName = component,
                    icon = iconBitmap
                )
            }
            .distinctBy { it.componentName }
            .sortedBy { it.label.lowercase() }
    }

    private fun saveCachedMetadata(entries: List<AppEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("l", e.label)
                    .put("p", e.packageName)
                    .put("c", e.componentName)
            )
        }
        prefs.edit().putString(KEY_CACHED_APPS, arr.toString()).apply()
    }

    private fun readCachedMetadata(): List<AppEntry> {
        val raw = prefs.getString(KEY_CACHED_APPS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        AppEntry(
                            label = obj.getString("l"),
                            packageName = obj.getString("p"),
                            componentName = obj.getString("c"),
                            icon = null
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "workbench_catalog"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_CACHED_APPS = "cached_apps_v1"
        private const val ICON_SIZE_PX = 96

        fun drawableToImageBitmap(drawable: Drawable, sizePx: Int): ImageBitmap {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            return bmp.asImageBitmap()
        }
    }
}
