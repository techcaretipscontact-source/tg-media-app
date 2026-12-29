package com.tgmedia.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi

/** Tells the app whether the phone has working internet right now. */
object NetworkStatus {
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private var started = false
    private var lastSent: String? = null

    /** Tells TDLib the network changed, so it reconnects at once. Repeats of the same state are skipped. */
    private fun tellTdlib(network: Network?, c: NetworkCapabilities?) {
        val type: TdApi.NetworkType = when {
            network == null || c == null -> TdApi.NetworkTypeNone()
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> TdApi.NetworkTypeWiFi()
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)) TdApi.NetworkTypeMobile()
                else TdApi.NetworkTypeMobileRoaming()
            else -> TdApi.NetworkTypeOther()
        }
        val key = "$network ${type.javaClass.simpleName} ${usable(c)}"
        if (key == lastSent) return
        TelegramAuth.request(TdApi.SetNetworkType(type)) { r ->
            // null means TDLib is not ready yet: try again on the next change.
            if (r != null) lastSent = key
        }
    }

    fun init(context: Context) {
        if (started) return
        started = true
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        _online.value = usable(cm.getNetworkCapabilities(cm.activeNetwork))
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    _online.value = usable(capabilities)
                    tellTdlib(network, capabilities)
                }

                override fun onLost(network: Network) {
                    _online.value = false
                    tellTdlib(null, null)
                }
            })
        }
    }

    private fun usable(c: NetworkCapabilities?): Boolean =
        c != null &&
            c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
