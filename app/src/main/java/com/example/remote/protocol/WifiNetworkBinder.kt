package com.example.remote.protocol

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Binds private LAN TCP sockets directly to the active Wi-Fi [Network] when available so Android's
 * multi-interface routing never sends local TV traffic over cellular or stale default routes.
 */
object WifiNetworkBinder {

  private val initialized = AtomicBoolean(false)
  @Volatile private var cachedWifiNetwork: Network? = null

  fun ensureInitialized(context: Context?) {
    if (context == null || !initialized.compareAndSet(false, true)) return
    runCatching {
      val appCtx = context.applicationContext ?: context
      val cm =
        appCtx.getSystemService(Context.CONNECTIVITY_SERVICE)
          as? ConnectivityManager ?: return
      cachedWifiNetwork = findWifiNetworkViaApi(cm)
      val request =
        NetworkRequest.Builder()
          .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
          .build()
      cm.registerNetworkCallback(
        request,
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            cachedWifiNetwork = pickPreferredWifi(cm, cachedWifiNetwork, network)
          }

          override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
              cachedWifiNetwork = pickPreferredWifi(cm, cachedWifiNetwork, network)
            }
          }

          override fun onLost(network: Network) {
            if (cachedWifiNetwork == network) {
              cachedWifiNetwork = findWifiNetworkViaApi(cm)
            }
          }
        },
      )
    }.onFailure {
      initialized.set(false)
    }
  }

  private fun pickPreferredWifi(
    cm: ConnectivityManager,
    existing: Network?,
    candidate: Network,
  ): Network {
    val candidateCaps = runCatching { cm.getNetworkCapabilities(candidate) }.getOrNull()
    if (candidateCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true) {
      return candidate
    }
    if (existing != null) {
      val existingCaps = runCatching { cm.getNetworkCapabilities(existing) }.getOrNull()
      if (existingCaps != null && existingCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
        return existing
      }
    }
    return candidate
  }

  private fun findWifiNetworkViaApi(cm: ConnectivityManager): Network? {
    val active = cm.activeNetwork
    if (active != null) {
      val activeCaps = cm.getNetworkCapabilities(active)
      if (
        activeCaps != null &&
        activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
      ) {
        return active
      }
    }
    @Suppress("DEPRECATION")
    val networks = cm.allNetworks
    var bestWifi: Network? = null
    for (network in networks) {
      val caps = cm.getNetworkCapabilities(network) ?: continue
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
          return network
        }
        if (bestWifi == null) {
          bestWifi = network
        }
      }
    }
    return bestWifi
  }

  fun isPrivateLanHost(host: String): Boolean {
    val clean = host.trim().lowercase()
    if (clean.isEmpty() || clean == "localhost" || clean == "127.0.0.1" || clean == "::1") {
      return false
    }
    val parts = clean.split('.')
    if (parts.size != 4) return false
    val octets = parts.map { it.toIntOrNull() ?: return false }
    if (octets.any { it !in 0..255 }) return false
    val first = octets[0]
    val second = octets[1]
    return when {
      first == 10 -> true
      first == 192 && second == 168 -> true
      first == 172 && second in 16..31 -> true
      first == 169 && second == 254 -> true
      else -> false
    }
  }

  fun findActiveWifiNetwork(context: Context?): Network? {
    if (context == null) return null
    ensureInitialized(context)
    return runCatching {
      val appCtx = context.applicationContext ?: context
      val cm =
        appCtx.getSystemService(Context.CONNECTIVITY_SERVICE)
          as? ConnectivityManager ?: return null
      val cached = cachedWifiNetwork
      if (cached != null) {
        val caps = cm.getNetworkCapabilities(cached)
        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
          return cached
        }
      }
      findWifiNetworkViaApi(cm).also { cachedWifiNetwork = it }
    }.getOrNull()
  }

  fun createPlainSocket(context: Context?, host: String): Socket {
    if (isPrivateLanHost(host)) {
      val wifiNetwork = findActiveWifiNetwork(context)
      if (wifiNetwork != null) {
        val boundSocket = runCatching { wifiNetwork.socketFactory.createSocket() }.getOrNull()
        if (boundSocket != null) {
          return boundSocket
        }
      }
    }
    return Socket()
  }

  fun connectPlainSocketWithFallback(
    context: Context?,
    host: String,
    port: Int,
    timeoutMs: Int,
    configure: (Socket) -> Unit = {},
  ): Socket {
    val wifiNetwork = if (isPrivateLanHost(host)) findActiveWifiNetwork(context) else null
    val startedAt = System.currentTimeMillis()
    if (wifiNetwork != null) {
      var boundSocket: Socket? = null
      try {
        boundSocket = wifiNetwork.socketFactory.createSocket()
        configure(boundSocket)
        val boundTimeoutMs = (timeoutMs * 6 / 10).coerceIn(900, timeoutMs)
        boundSocket.connect(InetSocketAddress(host, port), boundTimeoutMs)
        return boundSocket
      } catch (t: Throwable) {
        if (t is VirtualMachineError) throw t
        runCatching { boundSocket?.close() }
        if (cachedWifiNetwork == wifiNetwork) {
          cachedWifiNetwork = null
        }
      }
    }

    val elapsedMs = (System.currentTimeMillis() - startedAt).toInt().coerceAtLeast(0)
    val fallbackTimeoutMs =
      if (wifiNetwork != null) {
        (timeoutMs - elapsedMs).coerceIn(800, 1_200)
      } else {
        timeoutMs
      }
    val unboundSocket = Socket()
    try {
      configure(unboundSocket)
      unboundSocket.connect(InetSocketAddress(host, port), fallbackTimeoutMs)
      return unboundSocket
    } catch (t: Throwable) {
      runCatching { unboundSocket.close() }
      throw t
    }
  }

  fun isHostTcpReachable(
    context: Context?,
    host: String,
    port: Int,
    timeoutMs: Int = 450,
  ): Boolean {
    val cleanHost = host.trim()
    if (cleanHost.isEmpty() || port !in 1..65535) return false
    var socket: Socket? = null
    return try {
      socket =
        connectPlainSocketWithFallback(
          context = context,
          host = cleanHost,
          port = port,
          timeoutMs = timeoutMs,
        ) { s ->
          s.tcpNoDelay = true
          s.soTimeout = timeoutMs
        }
      true
    } catch (_: Throwable) {
      false
    } finally {
      runCatching { socket?.close() }
    }
  }

  fun isWifiTransportAvailable(context: Context?): Boolean =
    findActiveWifiNetwork(context) != null

  fun buildLinkSignature(linkProperties: LinkProperties?): String {
    if (linkProperties == null) return ""
    val iface = linkProperties.interfaceName.orEmpty()
    val addrs =
      linkProperties.linkAddresses
        .mapNotNull { it.address?.hostAddress?.takeIf { addr -> !addr.contains(':') } }
        .sorted()
        .joinToString(",")
    return "$iface|$addrs"
  }

  fun isLanIpv4Address(address: InetAddress?): Boolean {
    val v4 = address as? Inet4Address ?: return false
    val hostAddr = v4.hostAddress ?: return false
    return isPrivateLanHost(hostAddr)
  }

  fun findActiveWifiNetworkInterface(context: Context?): NetworkInterface? {
    val wifiNet = findActiveWifiNetwork(context)
    if (wifiNet != null && context != null) {
      val cm =
        runCatching {
          (context.applicationContext ?: context)
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull()
      val ifaceName =
        runCatching { cm?.getLinkProperties(wifiNet)?.interfaceName }
          .getOrNull()
          ?.takeIf { it.isNotBlank() }
      if (ifaceName != null) {
        val iface = runCatching { NetworkInterface.getByName(ifaceName) }.getOrNull()
        if (iface != null && runCatching { iface.isUp && iface.supportsMulticast() }.getOrDefault(false)) {
          return iface
        }
      }
    }
    return findMulticastLanInterfaces().firstOrNull()
  }

  fun findMulticastLanInterfaces(): List<NetworkInterface> =
    runCatching {
      Collections.list(NetworkInterface.getNetworkInterfaces()).filter { iface ->
        runCatching {
          !iface.isLoopback &&
            iface.isUp &&
            iface.supportsMulticast() &&
            Collections.list(iface.inetAddresses).any { isLanIpv4Address(it) }
        }.getOrDefault(false)
      }
    }.getOrDefault(emptyList())
}
