package com.cartdash.settings

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.cartdash.core.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking

/**
 * Local persistence. DataStore writes go to a temp file and are atomically renamed, so an
 * ignition power cut mid-write leaves the previous good copy intact. A corrupt file is
 * replaced with defaults instead of crashing the app.
 */
class Store(context: Context, scope: CoroutineScope) {
    private val dataStore = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler {
            AppLog.e("Store", "Settings file was corrupt and has been reset")
            emptyPreferences()
        },
        scope = scope,
        produceFile = { context.preferencesDataStoreFile("cartdash") },
    )

    private val kSettings = stringPreferencesKey("settings")
    private val kScenes = stringPreferencesKey("scenes")
    private val kRoof = stringPreferencesKey("roof_override")
    private val kTrip = stringPreferencesKey("trip")
    private val kBatterySoc = stringPreferencesKey("battery_soc")

    private val prefs = dataStore.data.catch { emit(emptyPreferences()) }

    // Loaded synchronously once at startup so the first frame already has the right IP/zones.
    private val initial: Preferences = runBlocking { prefs.first() }

    val settings: StateFlow<AppSettings> = prefs.map { AppSettings.fromJson(it[kSettings]) }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings.fromJson(initial[kSettings]))

    val scenesJson: StateFlow<String?> = prefs.map { it[kScenes] }
        .stateIn(scope, SharingStarted.Eagerly, initial[kScenes])

    val roofOverrideJson: StateFlow<String?> = prefs.map { it[kRoof] }
        .stateIn(scope, SharingStarted.Eagerly, initial[kRoof])

    val tripJson: String? get() = initial[kTrip]
    val batterySocJson: String? get() = initial[kBatterySoc]

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { p ->
            val current = AppSettings.fromJson(p[kSettings])
            p[kSettings] = transform(current).toJson()
        }
    }

    suspend fun saveScenes(json: String) = dataStore.edit { it[kScenes] = json }

    suspend fun saveRoofOverride(json: String?) = dataStore.edit {
        if (json == null) it.remove(kRoof) else it[kRoof] = json
    }

    suspend fun saveTrip(json: String) = dataStore.edit { it[kTrip] = json }
    suspend fun saveBatterySoc(json: String) = dataStore.edit { it[kBatterySoc] = json }
}
