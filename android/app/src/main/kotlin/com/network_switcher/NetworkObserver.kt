package com.network_switcher

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

@Suppress("DEPRECATION")
@SuppressLint("MissingPermission", "NewApi")
class NetworkObserver(private val context: Context, private val refresh: (Int?) -> Unit) {
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val controller = NetworkController.get(context)
    private var id: Int? = null
    private var cleanup: (() -> Unit)? = null
    private var listening = false
    private val listener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        override fun onSubscriptionsChanged() = refresh(null)
    }

    fun start() {
        if (!listening && controller.hasPhonePermission()) {
            listening = runCatching {
                subscriptions?.addOnSubscriptionsChangedListener(context.mainExecutor, listener)
                true
            }.getOrDefault(false)
        }
    }

    fun stop() {
        if (listening) runCatching { subscriptions?.removeOnSubscriptionsChangedListener(listener) }
        listening = false
        select(null)
    }

    fun select(next: Int?) {
        if (id == next) return
        cleanup?.invoke()
        cleanup = null
        controller.displayOverride = null
        id = next
        if (next == null || !controller.hasPhonePermission()) return
        val phone = context.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(next) ?: return
        fun display(info: TelephonyDisplayInfo) {
            if (id != next) return
            controller.displayOverride = next to when (info.overrideNetworkType) {
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE -> "5G NSA indicator"
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G advanced indicator"
                else -> "No 5G override reported"
            }
            refresh(next)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val callback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener,
                    TelephonyCallback.DataConnectionStateListener, TelephonyCallback.ActiveDataSubscriptionIdListener {
                    override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) = display(info)
                    override fun onDataConnectionStateChanged(state: Int, networkType: Int) = refresh(next)
                    override fun onActiveDataSubscriptionIdChanged(subId: Int) = refresh(null)
                }
                phone.registerTelephonyCallback(context.mainExecutor, callback)
                cleanup = { runCatching { phone.unregisterTelephonyCallback(callback) }; Unit }
            } else {
                val callback = object : PhoneStateListener() {
                    override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) = display(info)
                    override fun onDataConnectionStateChanged(state: Int, networkType: Int) = refresh(next)
                    override fun onActiveDataSubscriptionIdChanged(subId: Int) = refresh(null)
                }
                phone.listen(callback, PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED or
                    PhoneStateListener.LISTEN_DATA_CONNECTION_STATE or PhoneStateListener.LISTEN_ACTIVE_DATA_SUBSCRIPTION_ID_CHANGE)
                cleanup = { runCatching { phone.listen(callback, PhoneStateListener.LISTEN_NONE) }; Unit }
            }
        }
    }
}
