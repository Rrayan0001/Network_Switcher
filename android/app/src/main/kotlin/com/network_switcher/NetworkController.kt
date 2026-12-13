package com.network_switcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.store by preferencesDataStore("network_switcher")
typealias Payload = Map<String, Any?>

/**
 * Manual-mode controller. A normal app cannot read or change the preferred
 * network policy (that requires a signature/privileged permission or carrier
 * privileges), so this controller only reports SIM and connection status and
 * routes the user to Android network settings to make the change.
 */
@SuppressLint("MissingPermission")
class NetworkController private constructor(private val context: Context) {
    private val lock = Mutex()
    private val selection = intPreferencesKey("subscription")
    private val autoOff = booleanPreferencesKey("autoOff")

    suspend fun setAutoOff(enabled: Boolean) {
        context.store.edit { it[autoOff] = enabled }
        refresh()
    }
    private val theme = stringPreferencesKey("theme")
    private val haptics = booleanPreferencesKey("haptics")
    private val updates = MutableStateFlow<Payload>(mapOf("operationStatus" to "LOADING"))
    val state = updates.asStateFlow()
    @Volatile var displayOverride: Pair<Int, String>? = null

    suspend fun saveAppearance(themeMode: String?, useHaptics: Boolean?) {
        context.store.edit {
            if (themeMode in setOf("system", "light", "dark", "dynamic")) it[theme] = requireNotNull(themeMode)
            if (useHaptics != null) it[haptics] = useHaptics
        }
    }

    suspend fun appearance(): Payload {
        val prefs = context.store.data.first()
        return mapOf(
            "theme" to (prefs[theme] ?: "system"),
            "haptics" to (prefs[haptics] ?: true),
            "dynamicSeed" to if (Build.VERSION.SDK_INT >= 31) context.getColor(android.R.color.system_accent1_600) else null,
        )
    }

    private data class Sim(val id: Int, val slot: Int, val label: String)

    fun hasPhonePermission() =
        context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    private fun sims() = if (!hasPhonePermission()) emptyList() else runCatching {
        context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty().map {
            Sim(it.subscriptionId, it.simSlotIndex, it.carrierName?.toString().orEmpty())
        }
    }.getOrDefault(emptyList())

    fun subscriptions(): List<Payload> = sims().map {
        mapOf("subscriptionId" to it.id, "label" to label(it))
    }

    private fun label(sim: Sim) = "SIM ${sim.slot + 1}" + if (sim.label.isBlank()) "" else " · ${sim.label}"

    private suspend fun selected(list: List<Sim>, id: Int? = null): Sim? {
        val preferred = id ?: context.store.data.first()[selection]
        if (preferred != null) return list.firstOrNull { it.id == preferred }
        return list.firstOrNull { it.id == SubscriptionManager.getActiveDataSubscriptionId() }
            ?: list.firstOrNull { it.id == SubscriptionManager.getDefaultDataSubscriptionId() }
            ?: list.singleOrNull()
    }

    private fun airplane() =
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0

    private suspend fun snapshot(id: Int? = null): Payload {
        val list = sims()
        val sim = selected(list, id)
        val airplane = airplane()
        val connection = if (sim == null || airplane) null else runCatching {
            val phone = context.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(sim.id)
            if (phone?.dataState == TelephonyManager.DATA_CONNECTED) phone.dataNetworkType else null
        }.getOrNull()
        return mapOf(
            "subscriptionId" to sim?.id,
            "slotIndex" to sim?.slot,
            "simLabel" to sim?.let(::label),
            "subscriptions" to list.map {
                mapOf("subscriptionId" to it.id, "label" to label(it))
            },
            // A normal app cannot read the preferred policy; never guess it
            // from the connected technology or the 5G display indicator.
            "preferredMode" to "UNKNOWN",
            "connectedTechnology" to when (connection) {
                TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
                TelephonyManager.NETWORK_TYPE_NR -> "NR"
                null, TelephonyManager.NETWORK_TYPE_UNKNOWN -> "UNKNOWN"
                else -> "OTHER"
            },
            "displayTechnology" to displayOverride?.takeIf { !airplane && it.first == sim?.id }?.second,
            "backend" to "Accessibility",
            "switchResult" to SwitchService.lastResult,
            "autoOff" to (context.store.data.first()[autoOff] ?: true),
            "shutdownResult" to SwitchService.shutdownResult,
            "capability" to if (SwitchService.connected) "AUTOMATION" else "SETUP",
            "permissionStatus" to if (hasPhonePermission()) "GRANTED" else "DENIED",
            "phonePermission" to hasPhonePermission(),
            "operationStatus" to when {
                airplane -> "AIRPLANE_MODE"
                sim == null -> "NO_SIM"
                else -> "READY"
            },
            "lastVerifiedAt" to if (sim != null) System.currentTimeMillis() else null,
            "errorCode" to null,
            "canRestore" to false,
            "device" to "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
        )
    }

    suspend fun refresh(id: Int? = null): Payload = lock.withLock {
        snapshot(id).also { updates.value = it }
    }

    suspend fun select(id: Int?): Payload = lock.withLock {
        if (id == null || sims().any { it.id == id }) context.store.edit {
            if (id == null) it.remove(selection) else it[selection] = id
        }
        snapshot().also { updates.value = it }
    }

    companion object {
        @Volatile private var instance: NetworkController? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: NetworkController(context.applicationContext).also { instance = it }
        }
    }
}
