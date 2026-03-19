package ax.nd.aamediabridge.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.bridgeConfigDataStore: DataStore<Preferences> by preferencesDataStore(name = "bridge_config")

class BridgeConfigRepository(private val context: Context) {

    private val modeKey = stringPreferencesKey("bridge_mode")
    private val allowlistKey = stringSetPreferencesKey("manual_allowlist")

    val configFlow: Flow<BridgeConfig> = context.bridgeConfigDataStore.data.map { prefs ->
        val modeStr = prefs[modeKey] ?: BridgeMode.AUTO.name
        val mode = try {
            BridgeMode.valueOf(modeStr)
        } catch (e: IllegalArgumentException) {
            BridgeMode.AUTO
        }
        val allowlist = prefs[allowlistKey] ?: emptySet()
        BridgeConfig(mode = mode, manualAllowlist = allowlist)
    }

    suspend fun setMode(mode: BridgeMode) {
        context.bridgeConfigDataStore.edit { prefs ->
            prefs[modeKey] = mode.name
        }
    }

    suspend fun setManualAllowlist(allowlist: Set<String>) {
        context.bridgeConfigDataStore.edit { prefs ->
            prefs[allowlistKey] = allowlist
        }
    }
}
