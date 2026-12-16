// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/**
 * Erkennt Netzwerkwechsel (z. B. WLAN ↔ Mobilfunk) über den
 * `ConnectivityManager`-Standard-Callback. Es werden keine Standort- oder
 * Telefoniedaten gelesen und keine Verbindung im Hintergrund aufgebaut.
 *
 * Der erste `onAvailable`-Callback nach dem Registrieren beschreibt nur das
 * bereits aktive Netzwerk und löst keinen Reconnect aus. Ein Wechsel oder die
 * Rückkehr nach einem Verlust wird als [NetworkStatusEvent] gemeldet.
 */
class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val connectivityManager: ConnectivityManager? =
        context.applicationContext.getSystemService(ConnectivityManager::class.java)

    private val lock = Any()
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var listener: ((NetworkStatusEvent) -> Unit)? = null
    private var currentNetwork: Network? = null
    private var initialised = false

    override fun start(listener: (NetworkStatusEvent) -> Unit) {
        synchronized(lock) {
            if (callback != null) return
            val manager = connectivityManager ?: return
            this.listener = listener
            currentNetwork = manager.activeNetwork
            initialised = false
            val networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val notify: Boolean
                    synchronized(lock) {
                        val previous = currentNetwork
                        currentNetwork = network
                        notify = if (!initialised) {
                            initialised = true
                            false
                        } else {
                            previous != network
                        }
                    }
                    if (notify) dispatch(NetworkStatusEvent.AVAILABLE)
                }

                override fun onLost(network: Network) {
                    val notify: Boolean
                    synchronized(lock) {
                        if (currentNetwork == network) {
                            currentNetwork = null
                            notify = true
                        } else {
                            notify = false
                        }
                    }
                    if (notify) dispatch(NetworkStatusEvent.LOST)
                }
            }
            callback = networkCallback
            try {
                manager.registerDefaultNetworkCallback(networkCallback)
            } catch (e: Exception) {
                callback = null
                this.listener = null
                currentNetwork = null
                initialised = false
            }
        }
    }

    override fun stop() {
        val networkCallback: ConnectivityManager.NetworkCallback?
        synchronized(lock) {
            networkCallback = callback
            callback = null
            listener = null
            currentNetwork = null
            initialised = false
        }
        if (networkCallback != null) {
            runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        }
    }

    private fun dispatch(event: NetworkStatusEvent) {
        val current = synchronized(lock) { listener } ?: return
        runCatching { current(event) }
    }
}
