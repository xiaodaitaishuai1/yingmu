package com.aiyifan.app.core.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

internal fun sameSubnet(local: InetAddress, other: InetAddress, prefix: Int): Boolean {
    if (local !is Inet4Address || other !is Inet4Address || prefix !in 1..32) return false
    val different = ByteBuffer.wrap(local.address).int xor ByteBuffer.wrap(other.address).int
    return (different ushr (32 - prefix)) == 0
}

internal data class LanNetwork(val network: Network, val link: LinkAddress) {
    fun contains(ip: InetAddress): Boolean =
        ip is Inet4Address && ip.isSiteLocalAddress && sameSubnet(link.address, ip, link.prefixLength)

    companion object {
        fun current(context: Context): LanNetwork? {
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val network = manager.activeNetwork ?: return null
            val caps = manager.getNetworkCapabilities(network) ?: return null
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) return null
            val address = manager.getLinkProperties(network)?.linkAddresses?.firstOrNull {
                it.address is Inet4Address && it.address.isSiteLocalAddress && it.prefixLength in 1..32
            } ?: return null
            return LanNetwork(network, address)
        }
    }
}

private const val TYPE = "_ymtv._tcp."
private fun service(pin: String) = "YM-${pin.take(20)}"

@Suppress("DEPRECATION") // Android 7 supports the single-address NSD callback.
internal class LanDiscovery(context: Context) {
    private val manager = context.getSystemService(NsdManager::class.java)

    fun publish(pin: String, port: Int): Closeable {
        val listener = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        val info = NsdServiceInfo().apply {
            serviceName = service(pin)
            serviceType = TYPE
            setPort(port)
        }
        runCatching { manager?.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
        return Closeable { runCatching { manager?.unregisterService(listener) } }
    }

    suspend fun find(pin: String, lan: LanNetwork): LanAddress? {
        val nsd = manager ?: return null
        val result = CompletableDeferred<LanAddress?>()
        val resolving = AtomicBoolean()
        val resolve = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                result.complete(null)
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val ip = if (Build.VERSION.SDK_INT >= 34) {
                    info.hostAddresses.firstOrNull(lan::contains)
                } else info.host
                result.complete(
                    if (ip != null && lan.contains(ip) && info.port in 1024..65535) LanAddress(ip, info.port)
                    else null,
                )
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(type: String, error: Int) {
                result.complete(null)
            }

            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceName?.startsWith(service(pin)) == true && resolving.compareAndSet(false, true)) {
                    runCatching { nsd.resolveService(info, resolve) }.onFailure { result.complete(null) }
                }
            }

            override fun onDiscoveryStarted(type: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        return try {
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            withTimeoutOrNull(4_000) { result.await() }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }
}
