package com.silversmile.silvalauncher

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.launcherDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "silvalauncher_prefs"
)

data class LauncherLayoutState(
    val pinnedShelfPackages: List<String> = emptyList(),
    val desktopShortcutPackages: List<String> = emptyList(),
    val customWallpaperUri: String? = null,
    val geminiApiKey: String = ""
)

class LauncherPrefsStore(private val context: Context) {

    companion object {
        private val KEY_SHELF = stringPreferencesKey("pinned_shelf_packages")
        private val KEY_DESKTOP = stringPreferencesKey("desktop_shortcut_packages")
        private val KEY_WALLPAPER = stringPreferencesKey("custom_wallpaper_uri")
        private val KEY_GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        private const val DELIMITER = "|"
    }

    val layoutState: Flow<LauncherLayoutState> = context.launcherDataStore.data.map { prefs ->
        LauncherLayoutState(
            pinnedShelfPackages = prefs[KEY_SHELF]
                ?.takeIf { it.isNotBlank() }
                ?.split(DELIMITER)
                ?.distinct()
                ?: emptyList(),
            desktopShortcutPackages = prefs[KEY_DESKTOP]
                ?.takeIf { it.isNotBlank() }
                ?.split(DELIMITER)
                ?.distinct()
                ?: emptyList(),
            customWallpaperUri = prefs[KEY_WALLPAPER]?.takeIf { it.isNotBlank() },
            geminiApiKey = prefs[KEY_GEMINI_API_KEY].orEmpty()
        )
    }

    suspend fun initializeDefaultsIfEmpty(defaultShelf: List<String>, defaultDesktop: List<String>) {
        context.launcherDataStore.edit { prefs ->
            if (!prefs.contains(KEY_SHELF)) {
                prefs[KEY_SHELF] = defaultShelf.distinct().joinToString(DELIMITER)
            }
            if (!prefs.contains(KEY_DESKTOP)) {
                prefs[KEY_DESKTOP] = defaultDesktop.distinct().joinToString(DELIMITER)
            }
        }
    }

    suspend fun toggleShelfPin(packageName: String) {
        context.launcherDataStore.edit { prefs ->
            val current = prefs[KEY_SHELF]
                ?.takeIf { it.isNotBlank() }
                ?.split(DELIMITER)
                ?.toMutableList() ?: mutableListOf()

            if (current.contains(packageName)) {
                current.remove(packageName)
            } else {
                current.add(packageName)
            }
            prefs[KEY_SHELF] = current.distinct().joinToString(DELIMITER)
        }
    }

    suspend fun toggleDesktopShortcut(packageName: String) {
        context.launcherDataStore.edit { prefs ->
            val current = prefs[KEY_DESKTOP]
                ?.takeIf { it.isNotBlank() }
                ?.split(DELIMITER)
                ?.toMutableList() ?: mutableListOf()

            if (current.contains(packageName)) {
                current.remove(packageName)
            } else {
                current.add(packageName)
            }
            prefs[KEY_DESKTOP] = current.distinct().joinToString(DELIMITER)
        }
    }

    suspend fun setCustomWallpaperUri(uriString: String?) {
        context.launcherDataStore.edit { prefs ->
            if (uriString == null) {
                prefs.remove(KEY_WALLPAPER)
            } else {
                prefs[KEY_WALLPAPER] = uriString
            }
        }
    }

    suspend fun setGeminiApiKey(apiKey: String) {
        context.launcherDataStore.edit { prefs ->
            val cleaned = apiKey.trim()
            if (cleaned.isEmpty()) {
                prefs.remove(KEY_GEMINI_API_KEY)
            } else {
                prefs[KEY_GEMINI_API_KEY] = cleaned
            }
        }
    }
}
