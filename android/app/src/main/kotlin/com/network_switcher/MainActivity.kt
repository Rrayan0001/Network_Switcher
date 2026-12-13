package com.network_switcher

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : FlutterActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy { NetworkController.get(this) }
    private var stream: Job? = null
    private var commands: MethodChannel? = null
    private var events: EventChannel? = null
    private val observer by lazy { NetworkObserver(this) { current ->
        if (current == null || current == controller.state.value["subscriptionId"]) scope.launch { controller.refresh() }
    } }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        events = EventChannel(messenger, "com.networkswitcher/events").also {
            it.setStreamHandler(object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, sink: EventChannel.EventSink) {
                    stream?.cancel()
                    stream = scope.launch {
                        controller.state.collect { state ->
                            sink.success(state)
                            if (hasWindowFocus()) observer.select(state["subscriptionId"] as? Int)
                        }
                    }
                }
                override fun onCancel(arguments: Any?) { stream?.cancel(); stream = null }
            })
        }
        commands = MethodChannel(messenger, "com.networkswitcher/control").also { channel ->
            channel.setMethodCallHandler { call, result -> scope.launch {
                try {
                    val id = call.argument<Int>("subscriptionId")
                    when (call.method) {
                        "getCapabilities", "refresh", "getState" -> result.success(controller.refresh(id))
                        "getSubscriptions" -> result.success(controller.subscriptions())
                        "requestPhonePermission" -> {
                            if (!controller.hasPhonePermission()) requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 43)
                            result.success(controller.hasPhonePermission())
                        }
                        "selectSubscription" -> result.success(controller.select(id))
                        "toggleNetwork" -> result.success(SwitchService.request(this@MainActivity))
                        "disableAutomation" -> {
                            SwitchService.turnOff()
                            controller.refresh()
                            result.success(true)
                        }
                        "setAutoOff" -> {
                            controller.setAutoOff(requireNotNull(call.argument<Boolean>("enabled")))
                            result.success(true)
                        }
                        "openAccessibility" -> {
                            result.success(openAccessibility(this@MainActivity))
                        }
                        "requestPinnedShortcut" -> result.success(pinShortcut(this@MainActivity))
                        "requestAddTile" -> addTile(result)
                        "getAppearance" -> result.success(controller.appearance())
                        "saveAppearance" -> {
                            controller.saveAppearance(call.argument<String>("theme"), call.argument<Boolean>("haptics"))
                            result.success(controller.appearance())
                        }
                        "exportDiagnostics" -> {
                            val state = controller.refresh()
                            val allowed = listOf("device", "backend", "capability", "permissionStatus", "operationStatus",
                                "errorCode", "switchResult")
                            val report = allowed.joinToString("\n", prefix = "Network Switcher diagnostics\n") {
                                "$it: ${state[it] ?: "unknown"}"
                            }
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, report), "Share diagnostics"))
                            result.success(true)
                        }
                        else -> result.notImplemented()
                    }
                } catch (_: Exception) { result.error("UNAVAILABLE", "Android could not complete the request.", null) }
            } }
        }
    }

    private fun addTile(result: MethodChannel.Result) {
        if (Build.VERSION.SDK_INT < 33) { result.success(null); return }
        val statusBar = getSystemService(StatusBarManager::class.java)
        if (statusBar == null) { result.success(null); return }
        statusBar.requestAddTileService(ComponentName(this, NetworkTileService::class.java),
            "Network Switcher", Icon.createWithResource(this, R.drawable.ic_network), mainExecutor) { result.success(it) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            observer.start()
            observer.select(controller.state.value["subscriptionId"] as? Int)
            scope.launch { controller.refresh() }
        } else observer.stop()
    }

    override fun onResume() {
        super.onResume()
        scope.launch { controller.refresh() }
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        stream?.cancel()
        commands?.setMethodCallHandler(null)
        events?.setStreamHandler(null)
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onDestroy() { observer.stop(); scope.cancel(); super.onDestroy() }
}
