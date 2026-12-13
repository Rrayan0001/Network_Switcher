package com.network_switcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.widget.Toast
import kotlinx.coroutines.*

private val settingsPackages = setOf("com.android.settings", "com.android.phone",
    "com.oplus.wirelesssettings", "com.coloros.wirelesssettings")
private val preference = setOf("preferred network type", "preferred network mode", "network mode", "network type", "preferred network")
private val fiveSwitch = setOf("enable 5g", "use 5g", "allow 5g", "5g")
private val option = Regex("(5g|4g|lte)(?:\\s*/\\s*(?:4g|lte|3g|2g|wcdma|gsm))*(?:[ ,(-]+(?:auto(?: select| connect)?|recommended|preferred|default)\\)?)*")

private fun Node.label() = (text ?: contentDescription)?.toString()?.trim()?.lowercase().orEmpty()
private fun Node.mode(): Int? {
    val value = label().removePrefix("prefer ").replace("(autoconnect)", "(auto connect)")
    if (!option.matches(value)) return null
    return if (value.startsWith("5g")) 5 else 4
}

private fun Node.visibleNodes(): List<Node> = buildList {
    fun visit(node: Node, depth: Int) {
        if (depth > 24 || size >= 250) return
        if (node.isVisibleToUser) add(node)
        for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, depth + 1) }
    }
    visit(this@visibleNodes, 0)
}

private fun Node.row() = generateSequence(this) { it.parent }.take(5)
    .firstOrNull { it.isClickable && it.isEnabled && it.isVisibleToUser }
private fun Node.tap() = row()?.performAction(Node.ACTION_CLICK) == true

private fun Node.bounds() = Rect().also { getBoundsInScreen(it) }
private val simName = Regex("""\bsim\s*(?:card\s*)?([12])\b""")
private val jioName = Regex("""^jio(?:\b|4g|5g)""")
private val mobileTitles = setOf("mobile network", "mobile networks", "sim card & mobile data",
    "sim cards & mobile networks", "sim card & mobile network", "sim cards & mobile data", "sims")

// ColorOS may group the slot, carrier and number into one accessibility description.
private fun Node.simRank(slot: Int): Int {
    if (!isEnabled || isCheckable || bounds().isEmpty) return 0
    val labels = listOfNotNull(text, contentDescription).map {
        it.toString().replace('\u00a0', ' ').trim().lowercase()
    }
    val slots = labels.flatMap { label -> simName.findAll(label).map { it.groupValues[1].toInt() } }.toSet()
    return when {
        slots.isNotEmpty() && slots != setOf(slot) -> 0
        labels.any { simName.matches(it) } -> 3
        labels.any { simName.find(it)?.range?.first == 0 } -> 2
        labels.any { jioName.containsMatchIn(it) } -> 1
        else -> 0
    }
}

class SwitchService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var operation: Job? = null

    companion object {
        private var active: SwitchService? = null
        // Verification must survive onUnbind/onDestroy of the service being disabled.
        private val verifier = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var shutdown: Job? = null
        val stopping get() = shutdown?.isActive == true
        val connected get() = active != null && !stopping
        var shutdownResult: String? = null
            private set

        private fun isOff(context: Context): Boolean = runCatching {
            val self = ComponentName(context, SwitchService::class.java)
            val enabled = Settings.Secure.getString(context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            active == null && enabled.split(':').none { ComponentName.unflattenFromString(it) == self } &&
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .none { ComponentName.unflattenFromString(it.id) == self }
        }.getOrDefault(false)

        fun turnOff() {
            val service = active ?: return
            if (stopping) return
            val context = service.applicationContext
            shutdownResult = "Checking shutdown…"
            shutdown = verifier.launch {
                val controller = NetworkController.get(context)
                var verified = false
                for (attempt in 0..11) {
                    if ((attempt == 0 || attempt == 4) && active === service) {
                        runCatching { service.disableSelf() }
                    }
                    delay(250)
                    if (isOff(context)) {
                        delay(250)
                        if (isOff(context)) { verified = true; break }
                    }
                }
                val message = if (verified) "Network Switcher accessibility is off."
                    else "Off not confirmed. Check Network Switcher in Accessibility."
                shutdownResult = message
                shutdown = null
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                controller.refresh()
            }
            service.operation?.cancel()
        }
        @Volatile var lastResult: String? = null
            private set

        suspend fun request(activity: Activity, afterActivation: Boolean = false): Boolean {
            // Allow the system permission dialog to close before checking the foreground window.
            if (afterActivation) delay(700)
            val state = NetworkController.get(activity).refresh()
            if (stopping) {
                Toast.makeText(activity, "Checking shutdown…", Toast.LENGTH_SHORT).show()
                return true
            }
            val service = active
            val id = state["subscriptionId"] as? Int
            val problem = when {
                activity.isFinishing || activity.isDestroyed -> return false
                service?.operation?.isActive == true -> "Switch already in progress."
                service == null || state["phonePermission"] != true -> "Complete Network Switcher setup first."
                state["operationStatus"] == "AIRPLANE_MODE" -> "Turn off airplane mode first."
                id == null || (state["subscriptions"] as? List<*>)?.size != 1 -> "Select one active SIM to switch."
                activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false -> "Unlock to switch."
                afterActivation && service.trustedRoot() == null -> "Settings unavailable. Tap the tile to try again."
                !openNetworkSettings(if (afterActivation) service else activity, id) -> "Could not open mobile network settings."
                else -> null
            }
            if (problem != null) {
                Toast.makeText(activity, problem, Toast.LENGTH_LONG).show()
                if (service?.operation?.isActive == true) return true
                if (state["autoOff"] == true) turnOff()
                return false
            }
            service!!.start((state["slotIndex"] as? Int ?: -1) + 1, state["autoOff"] == true)
            return true
        }
    }

    override fun onServiceConnected() {
        active = this
        if (!stopping) shutdownResult = null
        scope.launch { NetworkController.get(this@SwitchService).refresh() }
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() { operation?.cancel() }
    override fun onUnbind(intent: Intent?): Boolean {
        if (active === this) active = null
        onInterrupt()
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        if (active === this) active = null
        scope.cancel()
        super.onDestroy()
    }

    private fun start(slot: Int, autoOff: Boolean) {
        operation = scope.launch {
            val result = try {
                automate(slot)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                "Settings unavailable. Check the preference."
            }
            lastResult = result
            Toast.makeText(this@SwitchService, result, Toast.LENGTH_LONG).show()
            NetworkController.get(this@SwitchService).refresh()
        }.also { job ->
            job.invokeOnCompletion {
                if (autoOff && active === this@SwitchService) turnOff()
            }
        }
    }

    private fun trustedRoot(): Node? {
        if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) return null
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (pkg !in settingsPackages) return null
        val info = packageManager.getApplicationInfo(pkg, 0)
        return root.takeIf { info.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
    }

    private fun openSim(label: Node, nodes: List<Node>, slot: Int, gestureOnly: Boolean): Boolean {
        val area = label.bounds()
        val x = area.centerX()
        val y = area.centerY()
        if (nodes.any { it.isCheckable && it.bounds().contains(x, y) }) return false
        // A SIM card can contain a separate enable/disable switch. Never click that switch.
        val row = label.row()
        if (!gestureOnly && row != null && !row.isCheckable &&
            row.visibleNodes().none { it.isCheckable } && row.performAction(Node.ACTION_CLICK)) return true

        // Some cards handle touch but don't expose ACTION_CLICK. Recheck the visible label
        // immediately before a single tap, without relying on device-specific coordinates.
        if (trustedRoot()?.windowId != label.windowId || !label.refresh() || !label.isVisibleToUser ||
            label.simRank(slot) == 0 || label.bounds() != area) return false
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 70)).build()
        return dispatchGesture(gesture, null, null)
    }

    private suspend fun automate(slot: Int): String {
        var entered = false
        var openedSim = false
        var simAttempt = -1
        var openedMobile = false
        var picker = false
        var current: Int? = null
        var target: Int? = null
        var failure = "Could not read mobile network settings."
        repeat(26) { tick ->
            delay(400)
            val root = trustedRoot() ?: run {
                if (entered) return "Left Settings. Check your network preference."
                return@repeat
            }
            entered = true
            val nodes = root.visibleNodes()
            val title = nodes.singleOrNull {
                val name = it.label()
                name in preference || name == "network mode sim $slot" || name == "network mode (sim $slot)" ||
                    name == "network mode sim$slot" || name == "network mode (sim$slot)"
            }
            val summary = title?.row()?.visibleNodes()?.mapNotNull { it.mode() }?.distinct()?.singleOrNull()
            val toggle = nodes.filter { it.label() in fiveSwitch }.mapNotNull { label ->
                label.row()?.visibleNodes()?.singleOrNull { it.isCheckable && it.className.toString().contains("Switch") }
            }.distinct().singleOrNull()
            val choices = nodes.filter { it.mode() != null }
            val selected = choices.filter { choice ->
                choice.row()?.visibleNodes()?.any { it.isChecked || it.isSelected } == true
            }.singleOrNull()?.mode()
            val observed = when {
                picker -> selected ?: summary
                toggle != null -> if (toggle.isChecked) 5 else 4
                else -> summary
            }
            // Once a change was attempted, only read back the preference. Never retry the tap.
            if (target != null) {
                if (observed != target) return@repeat
                val backs = 1 + listOf(openedMobile, openedSim, picker && selected != null && summary == null).count { it }
                for (step in 1..backs) {
                    if (trustedRoot() == null || !performGlobalAction(GLOBAL_ACTION_BACK)) break
                    delay(360)
                }
                return "Verified ${target}G preference in Settings."
            }
            failure = if (openedSim) "SIM card tapped. Network preference not found." else "Preferred network type not found."
            when {
                picker -> {
                    failure = "Could not identify the selected 4G/5G option."
                    if (choices.map { it.mode() }.toSet().size != 2) return@repeat
                    if (selected != null && current != null && selected != current) return "Preference changed. Try again."
                    val from = selected ?: current ?: return@repeat
                    val choice = choices.singleOrNull { it.mode() != from } ?: return@repeat
                    if (!choice.tap()) return "Network option unavailable."
                    target = choice.mode()
                }
                toggle != null -> {
                    target = if (toggle.isChecked) 4 else 5
                    if (!toggle.tap()) return "5G switch unavailable."
                }
                title != null -> {
                    current = summary
                    if (!title.tap()) return "Network preference unavailable."
                    picker = true
                }
                else -> {
                    val mobile = nodes.firstOrNull { it.label() in mobileTitles && it.row() != null }
                    val overview = nodes.any { it.label() in mobileTitles || it.label() == "mobile data" }
                    val sim = if (overview && slot in 1..2) nodes.map { it to it.simRank(slot) }
                        .filter { it.second > 0 }.maxByOrNull { it.second }?.first else null
                    if (sim != null) {
                        // Retry only a navigation click that left us on Mobile network.
                        if (simAttempt < 0) {
                            simAttempt = tick
                            openedSim = openSim(sim, nodes, slot, gestureOnly = false)
                        } else if (tick == simAttempt + 4 && nodes.any { it.label() in mobileTitles }) {
                            openedSim = openSim(sim, nodes, slot, gestureOnly = true) || openedSim
                        }
                        failure = "SIM $slot found but did not open."
                    } else if (!openedSim && !openedMobile && mobile != null && mobile.row()?.visibleNodes()?.none { it.isCheckable } == true) {
                        openedMobile = mobile.tap()
                    } else if (overview) {
                        failure = "Mobile network opened. Active SIM card not recognized."
                    }
                }
            }
        }
        return if (target == null) failure else "Could not verify ${target}G. Check Settings before retrying."
    }
}
