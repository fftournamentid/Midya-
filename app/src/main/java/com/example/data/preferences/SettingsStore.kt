package com.example.data.preferences

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mediasaver_settings"
)

/**
 * Visual theme brand style options.
 */
enum class AppThemeStyle {
    AMAZON,
    ZOMATO
}

/**
 * Light / Dark / Follow-System appearance modes.
 */
enum class AppThemeMode {
    LIGHT,
    DARK,
    SYSTEM
}

/**
 * Immutable snapshot of user settings.
 */
data class UserSettings(
    val themeStyle: AppThemeStyle = AppThemeStyle.ZOMATO,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val wifiOnlyDownloads: Boolean = true,
    val maxParallelDownloads: Int = 2,
    val downloadFolderUri: String? = null,
    val downloadFolderLabel: String? = null,
    val deviceName: String = defaultDeviceName()
)

fun defaultDeviceName(): String {
    val model = Build.MODEL?.trim().orEmpty()
    val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
    return when {
        model.isBlank() -> "Android Phone"
        manufacturer.isNotBlank() && !model.startsWith(manufacturer, ignoreCase = true) ->
            "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
        else -> model
    }
}

/**
 * DataStore-backed preferences repository for app settings.
 */
class SettingsStore(private val context: Context) {

    private object Keys {
        val THEME_STYLE = stringPreferencesKey("theme_style")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only_downloads")
        val MAX_PARALLEL = intPreferencesKey("max_parallel_downloads")
        val FOLDER_URI = stringPreferencesKey("download_folder_uri")
        val FOLDER_LABEL = stringPreferencesKey("download_folder_label")
        val DEVICE_NAME = stringPreferencesKey("device_name")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        val style = prefs[Keys.THEME_STYLE]
            ?.let { runCatching { AppThemeStyle.valueOf(it) }.getOrNull() }
            ?: AppThemeStyle.ZOMATO
        val mode = prefs[Keys.THEME_MODE]
            ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.SYSTEM
        val wifiOnly = prefs[Keys.WIFI_ONLY] ?: true
        val maxParallel = (prefs[Keys.MAX_PARALLEL] ?: 2).coerceIn(1, 3)
        val folderUri = prefs[Keys.FOLDER_URI]
        val folderLabel = prefs[Keys.FOLDER_LABEL]
        val deviceName = prefs[Keys.DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: defaultDeviceName()

        UserSettings(
            themeStyle = style,
            themeMode = mode,
            wifiOnlyDownloads = wifiOnly,
            maxParallelDownloads = maxParallel,
            downloadFolderUri = folderUri,
            downloadFolderLabel = folderLabel,
            deviceName = deviceName
        )
    }

    suspend fun current(): UserSettings = settingsFlow.first()

    suspend fun setThemeStyle(style: AppThemeStyle) {
        context.settingsDataStore.edit { it[Keys.THEME_STYLE] = style.name }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setMaxParallelDownloads(count: Int) {
        context.settingsDataStore.edit { it[Keys.MAX_PARALLEL] = count.coerceIn(1, 3) }
    }

    suspend fun setDownloadFolder(uriString: String?, displayLabel: String?) {
        context.settingsDataStore.edit { prefs ->
            if (uriString.isNullOrBlank()) {
                prefs.remove(Keys.FOLDER_URI)
                prefs.remove(Keys.FOLDER_LABEL)
            } else {
                prefs[Keys.FOLDER_URI] = uriString
                if (!displayLabel.isNullOrBlank()) {
                    prefs[Keys.FOLDER_LABEL] = displayLabel
                }
            }
        }
    }

    suspend fun setDeviceName(name: String) {
        val cleaned = name.trim().take(40)
        context.settingsDataStore.edit { prefs ->
            if (cleaned.isBlank()) {
                prefs.remove(Keys.DEVICE_NAME)
            } else {
                prefs[Keys.DEVICE_NAME] = cleaned
            }
        }
    }
}
