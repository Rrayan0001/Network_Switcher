package com.network_switcher

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.telephony.SubscriptionManager
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private fun settingsIntent(context: Context, id: Int? = null): Intent? = listOf(
    Settings.ACTION_NETWORK_OPERATOR_SETTINGS,
    Settings.ACTION_WIRELESS_SETTINGS,
    Settings.ACTION_SETTINGS,
).firstNotNullOfOrNull { action ->
    val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (id != null && action == Settings.ACTION_NETWORK_OPERATOR_SETTINGS) {
        intent.putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, id)
    }
    intent.takeIf { it.resolveActivity(context.packageManager) != null }
}

fun openNetworkSettings(context: Context, id: Int? = null): Boolean {
    val intent = settingsIntent(context, id) ?: return false
    return runCatching { context.startActivity(intent) }.isSuccess
}

private fun appIntent(context: Context) =
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

fun openAccessibility(activity: Activity): Boolean {
    // Stock Android reserves this route for installers. Use it only if Settings
    // actually exposes it to our caller; otherwise open the public overview.
    val details = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
        .setPackage("com.android.settings")
        .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(activity, SwitchService::class.java).flattenToString())
    val info = activity.packageManager.resolveActivity(details, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
    if (info?.exported == true && (info.permission == null ||
            activity.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)) {
        if (runCatching { activity.startActivity(details) }.isSuccess) return true
    }
    return runCatching { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.isSuccess
}

fun pinShortcut(context: Context): Boolean {
    val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
    if (!manager.isRequestPinShortcutSupported) return false
    return manager.requestPinShortcut(
        ShortcutInfo.Builder(context, "network_switcher")
            .setShortLabel("Switch 4G / 5G")
            .setIcon(Icon.createWithResource(context, R.drawable.ic_network))
            .setIntent(Intent(Intent.ACTION_VIEW, null, context, ShortcutActivity::class.java)).build(),
        null,
    )
}

class TileSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!openNetworkSettings(this)) startActivity(appIntent(this))
        finish()
    }
}

class NetworkTileService : TileService() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val controller by lazy { NetworkController.get(this) }
    private var listening: Job? = null

    override fun onStartListening() {
        listening?.cancel()
        listening = scope.launch {
            render(mapOf("operationStatus" to "LOADING"))
            controller.refresh()
            controller.state.collect { render(it) }
        }
    }

    private fun render(state: Payload) {
        val tile = qsTile ?: return
        val busy = state["operationStatus"] == "LOADING"
        val connected = when (state["connectedTechnology"]) {
            "LTE" -> "4G LTE"
            "NR" -> "5G NR"
            else -> null
        }
        tile.label = "Switch 4G / 5G"
        tile.subtitle = when {
            busy -> "Checking…"
            SwitchService.stopping -> "Checking shutdown…"
            !SwitchService.connected -> "Enable accessibility"
            connected != null -> "Connected: $connected"
            else -> "Tap to switch"
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_network)
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) { unlockAndRun { if (!isLocked) openSettings() }; return }
        openSettings()
    }

    @Suppress("DEPRECATION")
    private fun openSettings() {
        if (SwitchService.stopping) return
        val target = when {
            !controller.hasPhonePermission() -> appIntent(this)
            else -> Intent(this, WidgetActivity::class.java)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this, 2, target,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        } else {
            startActivityAndCollapse(target)
        }
    }

    override fun onStopListening() { listening?.cancel() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

class NetworkWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val action = PendingIntent.getActivity(
            context, 1, Intent(context, WidgetActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        for (id in ids) manager.updateAppWidget(
            id,
            RemoteViews(context.packageName, R.layout.network_widget).apply {
                setOnClickPendingIntent(R.id.widget_button, action)
            },
        )
    }
}

/** Launcher-accessible entry point. It accepts no parameters. */
open class ShortcutActivity : Activity() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    protected open val confirm = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) { finish(); return }
        if (confirm) {
            AlertDialog.Builder(this)
                .setTitle("Switch 4G / 5G?")
                .setMessage("Change the preferred network on your SIM.")
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setPositiveButton("Switch") { _, _ -> openSettings() }
                .setOnCancelListener { finish() }
                .show()
        } else if (savedInstanceState == null) {
            openSettings()
        } else {
            finish()
        }
    }

    private var waiting = false

    private fun openSettings() = scope.launch {
        if (!confirm && !SwitchService.connected && !SwitchService.stopping &&
            NetworkController.get(this@ShortcutActivity).hasPhonePermission()) {
            val ticket = pending.begin(SystemClock.elapsedRealtime())
            waiting = true
            try {
                if (!openAccessibility(this@ShortcutActivity)) {
                    Toast.makeText(this@ShortcutActivity, "Could not open Accessibility.", Toast.LENGTH_LONG).show()
                    return@launch
                }
                Toast.makeText(this@ShortcutActivity, "Enable Network Switcher within 45 seconds to switch once.", Toast.LENGTH_LONG).show()
                while (pending.valid(ticket, SystemClock.elapsedRealtime())) {
                    delay(150)
                    if (!SwitchService.connected) continue
                    if (pending.consume(ticket, SystemClock.elapsedRealtime())) {
                        waiting = false
                        SwitchService.request(this@ShortcutActivity, afterActivation = true)
                        return@launch
                    }
                }
            } finally {
                pending.cancel(ticket)
                waiting = false
                finish()
            }
            return@launch
        }
        pending.clear()
        if (!SwitchService.request(this@ShortcutActivity) && !isFinishing) {
            startActivity(appIntent(this@ShortcutActivity))
        }
        finish()
    }

    override fun onRestart() {
        super.onRestart()
        if (waiting) {
            scope.cancel()
            finish()
        }
    }

    private companion object { val pending = PendingSwitch() }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

class WidgetActivity : ShortcutActivity() { override val confirm = false }
