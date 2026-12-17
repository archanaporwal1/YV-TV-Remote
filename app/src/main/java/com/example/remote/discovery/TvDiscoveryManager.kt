package com.example.remote.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class DiscoveredTv(
  val serviceName: String,
  val displayName: String,
  val ipAddress: String,
  val port: Int,
)

class TvDiscoveryManager(context: Context) {

  private val appContext = context.applicationContext
  private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
  private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

  private val _discoveredTvs = MutableStateFlow<List<DiscoveredTv>>(emptyList())
  val discoveredTvs: StateFlow<List<DiscoveredTv>> = _discoveredTvs.asStateFlow()

  private val _isScanning = MutableStateFlow(false)
  val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

  private val _scanError = MutableStateFlow<String?>(null)
  val scanError: StateFlow<String?> = _scanError.asStateFlow()

  private val ioExceptionHandler =
    CoroutineExceptionHandler { _, throwable ->
      if (throwable is VirtualMachineError) throw throwable
    }
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + ioExceptionHandler)
  private var resolveQueueChannel: Channel<NsdServiceInfo>? = null
  private var resolveWorkerJob: Job? = null
  private var mdnsProbeJob: Job? = null
  private var discoveryListener: NsdManager.DiscoveryListener? = null
  private var multicastLock: WifiManager.MulticastLock? = null
  private val activeInfoCallbacks =
    ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()
  private val pendingRemovalJobs = ConcurrentHashMap<String, Job>()
  private val callbackExecutor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

  @Synchronized
  fun startScan() {
    if (_isScanning.value) return
    val manager = nsdManager
    if (manager == null) {
      _scanError.value = "Network discovery service unavailable on this device. Use Manual IP."
      return
    }
    _scanError.value = null

    acquireMulticastLock()

    val channel = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    resolveQueueChannel = channel
    val inFlightResolutions = ConcurrentHashMap.newKeySet<String>()

    resolveWorkerJob =
      scope.launch {
        for (serviceInfo in channel) {
          val svcName = serviceInfo.serviceName.orEmpty()
          try {
            val resolved = resolveSequentially(serviceInfo)
            if (resolved != null) {
              upsertDiscoveredTv(resolved)
            }
          } finally {
            if (svcName.isNotBlank()) {
              inFlightResolutions.remove(svcName)
            }
          }
        }
      }

    // Wake sleepy TVs immediately with a lightweight active mDNS PTR query burst
    mdnsProbeJob?.cancel()
    mdnsProbeJob =
      scope.launch {
        sendMdnsPtrProbe()
        delay(MDNS_SECOND_PROBE_DELAY_MS)
        if (isActive && _isScanning.value) {
          sendMdnsPtrProbe()
        }
      }

    val listener =
      object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String) {
          _isScanning.value = true
        }

        override fun onServiceFound(service: NsdServiceInfo) {
          runCatching {
            val type = service.serviceType.orEmpty()
            val name = service.serviceName.orEmpty()
            if (name.isNotBlank()) {
              cancelPendingRemoval(name)
            }
            if (type.contains(SERVICE_TYPE_MATCH) && name.isNotBlank()) {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (!activeInfoCallbacks.containsKey(name)) {
                  registerModernServiceInfoCallback(manager, service, name)
                }
              } else if (inFlightResolutions.add(name)) {
                val enqueued = resolveQueueChannel?.trySend(service)?.isSuccess == true
                if (!enqueued) {
                  inFlightResolutions.remove(name)
                }
              }
            }
          }
        }

        override fun onServiceLost(service: NsdServiceInfo) {
          runCatching {
            val name = service.serviceName.orEmpty()
            if (name.isNotBlank()) {
              inFlightResolutions.remove(name)
              unregisterModernServiceInfoCallback(manager, name)
              scheduleRemovalAfterGracePeriod(name)
            }
          }
        }

        override fun onDiscoveryStopped(serviceType: String) {
          _isScanning.value = false
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
          _isScanning.value = false
          _scanError.value = "Discovery failed to start (code $errorCode). Check Wi-Fi connection."
          stopScanInternal()
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
          _isScanning.value = false
        }
      }

    discoveryListener = listener
    try {
      manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
      _isScanning.value = true
    } catch (t: Throwable) {
      _isScanning.value = false
      _scanError.value = t.message ?: "Unable to start mDNS discovery."
      stopScanInternal()
    }
  }

  @Synchronized
  fun stopScan() {
    stopScanInternal()
  }

  @Synchronized
  private fun stopScanInternal() {
    mdnsProbeJob?.cancel()
    mdnsProbeJob = null
    discoveryListener?.let { listener ->
      try {
        nsdManager?.stopServiceDiscovery(listener)
      } catch (_: Throwable) {
      }
    }
    discoveryListener = null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val manager = nsdManager
      val snapshot = activeInfoCallbacks.keys.toList()
      snapshot.forEach { key ->
        unregisterModernServiceInfoCallback(manager, key)
      }
    }
    pendingRemovalJobs.values.forEach { it.cancel() }
    pendingRemovalJobs.clear()
    runCatching { resolveQueueChannel?.close() }
    resolveQueueChannel = null
    resolveWorkerJob?.cancel()
    resolveWorkerJob = null
    releaseMulticastLock()
    _isScanning.value = false
  }

  private fun cancelPendingRemoval(serviceName: String) {
    pendingRemovalJobs.remove(serviceName)?.cancel()
  }

  private fun scheduleRemovalAfterGracePeriod(serviceName: String) {
    pendingRemovalJobs.remove(serviceName)?.cancel()
    val job =
      scope.launch {
        delay(SERVICE_LOST_GRACE_MS)
        _discoveredTvs.update { current ->
          current.filterNot { it.serviceName == serviceName }
        }
        pendingRemovalJobs.remove(serviceName)
      }
    pendingRemovalJobs[serviceName] = job
  }

  private fun upsertDiscoveredTv(resolved: DiscoveredTv) {
    if (resolved.serviceName.isNotBlank()) {
      cancelPendingRemoval(resolved.serviceName)
    }
    _discoveredTvs.update { current ->
      val filtered =
        current.filterNot {
          it.ipAddress == resolved.ipAddress || it.serviceName == resolved.serviceName
        }
      (filtered + resolved).sortedBy { it.displayName.lowercase() }
    }
  }

  private fun sendMdnsPtrProbe() {
    runCatching {
      val queryBytes = buildMdnsPtrQueryPacket(MDNS_SERVICE_QUERY_NAME)
      val multicastAddr = InetAddress.getByName(MDNS_MULTICAST_GROUP)
      DatagramSocket().use { udpSocket ->
        udpSocket.soTimeout = 500
        val packet = DatagramPacket(queryBytes, queryBytes.size, multicastAddr, MDNS_PORT)
        udpSocket.send(packet)
      }
    }
  }

  private fun registerModernServiceInfoCallback(
    manager: NsdManager,
    service: NsdServiceInfo,
    serviceName: String,
  ) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
    val callback =
      object : NsdManager.ServiceInfoCallback {
        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
          activeInfoCallbacks.remove(serviceName)
          resolveQueueChannel?.trySend(service)
        }

        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
          runCatching {
            val tv = toDiscoveredTv(serviceInfo)
            if (tv != null) {
              upsertDiscoveredTv(tv)
            }
          }
        }

        override fun onServiceLost() {
          runCatching {
            scheduleRemovalAfterGracePeriod(serviceName)
          }
        }

        override fun onServiceInfoCallbackUnregistered() {
          activeInfoCallbacks.remove(serviceName)
        }
      }

    val previous = activeInfoCallbacks.put(serviceName, callback)
    if (previous != null) {
      runCatching { manager.unregisterServiceInfoCallback(previous) }
    }
    val registered =
      runCatching {
        manager.registerServiceInfoCallback(service, callbackExecutor, callback)
      }
    if (registered.isFailure) {
      activeInfoCallbacks.remove(serviceName)
      resolveQueueChannel?.trySend(service)
    }
  }

  private fun unregisterModernServiceInfoCallback(manager: NsdManager?, serviceName: String) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
    val cb = activeInfoCallbacks.remove(serviceName) ?: return
    runCatching { manager?.unregisterServiceInfoCallback(cb) }
  }

  private fun toDiscoveredTv(resolvedService: NsdServiceInfo): DiscoveredTv? {
    val ipv4Address = extractIpv4Address(resolvedService)
    if (ipv4Address.isNullOrBlank()) return null
    val svcName = resolvedService.serviceName.orEmpty()
    val friendlyName =
      extractFriendlyName(resolvedService)
        ?: svcName.ifBlank { "Android TV" }
    return DiscoveredTv(
      serviceName = svcName,
      displayName = friendlyName,
      ipAddress = ipv4Address,
      port = resolvedService.port.takeIf { it > 0 } ?: DEFAULT_REMOTE_PORT,
    )
  }

  @Suppress("DEPRECATION")
  private suspend fun resolveSequentially(serviceInfo: NsdServiceInfo): DiscoveredTv? {
    val manager = nsdManager ?: return null
    repeat(2) { attempt ->
      val result =
        withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
          suspendCancellableCoroutine<Pair<Boolean, DiscoveredTv?>> { continuation ->
            val completed = AtomicBoolean(false)
            val resolveListener =
              object : NsdManager.ResolveListener {
                override fun onResolveFailed(failedService: NsdServiceInfo, errorCode: Int) {
                  if (completed.compareAndSet(false, true) && continuation.isActive) {
                    val shouldRetry = errorCode == NsdManager.FAILURE_ALREADY_ACTIVE
                    continuation.resume(shouldRetry to null)
                  }
                }

                override fun onServiceResolved(resolvedService: NsdServiceInfo) {
                  if (!completed.compareAndSet(false, true) || !continuation.isActive) return
                  val tv = runCatching { toDiscoveredTv(resolvedService) }.getOrNull()
                  continuation.resume(false to tv)
                }
              }

            try {
              manager.resolveService(serviceInfo, resolveListener)
            } catch (_: Throwable) {
              if (completed.compareAndSet(false, true) && continuation.isActive) {
                continuation.resume(false to null)
              }
            }
          }
        }
      if (result?.second != null) return result.second
      if (result?.first == true && attempt == 0) {
        kotlinx.coroutines.delay(250L)
      } else {
        return null
      }
    }
    return null
  }

  @Suppress("DEPRECATION")
  private fun extractIpv4Address(serviceInfo: NsdServiceInfo): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val ipv4 = runCatching { serviceInfo.hostAddresses.firstOrNull { it is Inet4Address } }.getOrNull()
      if (ipv4?.hostAddress != null) return ipv4.hostAddress
    }
    val host = runCatching { serviceInfo.host }.getOrNull()
    return if (host is Inet4Address) host.hostAddress else host?.hostAddress?.takeIf { !it.contains(':') }
  }

  private fun extractFriendlyName(serviceInfo: NsdServiceInfo): String? {
    val attributes = runCatching { serviceInfo.attributes }.getOrNull() ?: return null
    val rawName = attributes["fn"] ?: attributes["n"] ?: return null
    return rawName.toString(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
  }

  private fun acquireMulticastLock() {
    if (multicastLock?.isHeld == true) return
    try {
      val lock = wifiManager?.createMulticastLock("yvtv_remote_mdns_lock")?.apply {
        setReferenceCounted(false)
        acquire()
      }
      multicastLock = lock
    } catch (_: Throwable) {
    }
  }

  private fun releaseMulticastLock() {
    try {
      if (multicastLock?.isHeld == true) {
        multicastLock?.release()
      }
    } catch (_: Throwable) {
    } finally {
      multicastLock = null
    }
  }

  companion object {
    private const val SERVICE_TYPE = "_androidtvremote2._tcp."
    private const val SERVICE_TYPE_MATCH = "_androidtvremote2._tcp"
    private const val MDNS_SERVICE_QUERY_NAME = "_androidtvremote2._tcp.local"
    private const val MDNS_MULTICAST_GROUP = "224.0.0.251"
    private const val MDNS_PORT = 5353
    private const val MDNS_SECOND_PROBE_DELAY_MS = 220L
    private const val SERVICE_LOST_GRACE_MS = 2_500L
    private const val RESOLVE_TIMEOUT_MS = 3_500L
    private const val DEFAULT_REMOTE_PORT = 6466

    internal fun buildMdnsPtrQueryPacket(serviceFqdn: String): ByteArray {
      val out = ByteArrayOutputStream(64)
      // Header: ID=0, Flags=0 (Standard Query), QDCOUNT=1, ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
      out.write(0x00); out.write(0x00)
      out.write(0x00); out.write(0x00)
      out.write(0x00); out.write(0x01)
      out.write(0x00); out.write(0x00)
      out.write(0x00); out.write(0x00)
      out.write(0x00); out.write(0x00)
      // QNAME labels
      serviceFqdn.trimEnd('.').split('.').forEach { label ->
        val bytes = label.toByteArray(Charsets.UTF_8)
        if (bytes.isNotEmpty() && bytes.size <= 63) {
          out.write(bytes.size)
          out.write(bytes)
        }
      }
      out.write(0x00) // Root label
      // QTYPE = PTR (12)
      out.write(0x00); out.write(0x0C)
      // QCLASS = IN (1)
      out.write(0x00); out.write(0x01)
      return out.toByteArray()
    }
  }
}
