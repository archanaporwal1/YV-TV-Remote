package com.example.remote.protocol

import android.content.Context
import android.os.Build
import com.example.proto.remote.RemoteAppLinkLaunchRequest
import com.example.proto.remote.RemoteConfigure
import com.example.proto.remote.RemoteDeviceInfo
import com.example.proto.remote.RemoteDirection
import com.example.proto.remote.RemoteEditInfo
import com.example.proto.remote.RemoteImeBatchEdit
import com.example.proto.remote.RemoteImeObject
import com.example.proto.remote.RemoteKeyCode
import com.example.proto.remote.RemoteKeyInject
import com.example.proto.remote.RemoteMessage
import com.example.proto.remote.RemotePingRequest
import com.example.proto.remote.RemotePingResponse
import com.example.proto.remote.RemoteSetActive
import com.example.remote.data.OttLaunchPlan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket

data class TvVolumeState(
  val level: Int = 0,
  val max: Int = 0,
  val isMuted: Boolean = false,
  val playerModel: String = "",
  val isAvailable: Boolean = false,
)

data class DetectedTvAppSignal(
  val packageName: String,
  val label: String,
)

enum class OttLaunchOutcome {
  LAUNCHED_NATIVE_APP,
  OPENED_IN_BROWSER,
  FAILED,
}

class RemoteControlClient(
  private val certificateManager: CertificateManager,
  private val appContext: Context? = null,
  private val keepaliveIntervalMs: Long = DEFAULT_KEEPALIVE_INTERVAL_MS,
  private val socketReadTimeoutMs: Int = DEFAULT_SOCKET_READ_TIMEOUT_MS,
  private val staleConnectionTimeoutMs: Long = DEFAULT_STALE_CONNECTION_TIMEOUT_MS,
) {

  sealed class SessionEvent {
    data object Disconnected : SessionEvent()
    data object Connecting : SessionEvent()
    data object Connected : SessionEvent()
    data class PairingRequired(
      val reason: String,
      val isExplicitTlsRejection: Boolean = true,
      val eventId: Long = nextEventId(),
    ) : SessionEvent()

    data class ConnectionLost(
      val message: String,
      val eventId: Long = nextEventId(),
    ) : SessionEvent()

    data class Error(
      val message: String,
      val eventId: Long = nextEventId(),
    ) : SessionEvent()
  }

  private val _sessionEvent = MutableStateFlow<SessionEvent>(SessionEvent.Disconnected)
  val sessionEvent: StateFlow<SessionEvent> = _sessionEvent.asStateFlow()

  private val _sessionTransitions = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 64)
  val sessionTransitions: SharedFlow<SessionEvent> = _sessionTransitions.asSharedFlow()

  private fun emitSessionEvent(event: SessionEvent) {
    _sessionEvent.value = event
    _sessionTransitions.tryEmit(event)
  }

  data class ImeShowSignal(
    val fieldCounter: Int,
    val appPackage: String,
    val isExplicitShowRequest: Boolean,
  )

  private val _activeTvAppLabel = MutableStateFlow("")
  val activeTvAppLabel: StateFlow<String> = _activeTvAppLabel.asStateFlow()

  private val _activeTvPackage = MutableStateFlow("")
  val activeTvPackage: StateFlow<String> = _activeTvPackage.asStateFlow()

  private val _volumeState = MutableStateFlow(TvVolumeState())
  val volumeState: StateFlow<TvVolumeState> = _volumeState.asStateFlow()

  private val _appLinkErrors = MutableSharedFlow<String>(extraBufferCapacity = 32)
  val appLinkErrors: SharedFlow<String> = _appLinkErrors.asSharedFlow()

  private val _keyRejectionEvents = MutableSharedFlow<RemoteKeyCode>(extraBufferCapacity = 32)
  val keyRejectionEvents: SharedFlow<RemoteKeyCode> = _keyRejectionEvents.asSharedFlow()

  private val _detectedTvApp = MutableSharedFlow<DetectedTvAppSignal>(extraBufferCapacity = 16)
  val detectedTvApp: SharedFlow<DetectedTvAppSignal> = _detectedTvApp.asSharedFlow()

  private val _connectionLatencyMs = MutableStateFlow<Int?>(null)
  val connectionLatencyMs: StateFlow<Int?> = _connectionLatencyMs.asStateFlow()

  private val _isTvKeyboardOpen = MutableStateFlow(false)
  val isTvKeyboardOpen: StateFlow<Boolean> = _isTvKeyboardOpen.asStateFlow()

  private val _tvImeFieldText = MutableStateFlow("")
  val tvImeFieldText: StateFlow<String> = _tvImeFieldText.asStateFlow()

  private val _imeShowEvents = MutableSharedFlow<ImeShowSignal>(extraBufferCapacity = 16)
  val imeShowEvents: SharedFlow<ImeShowSignal> = _imeShowEvents.asSharedFlow()

  private val writeMutex = Mutex()
  private val pingCheckMutex = Mutex()
  private val appLinkLaunchMutex = Mutex()
  private var scope: CoroutineScope? = null
  private var readerJob: Job? = null
  private var keepaliveJob: Job? = null
  @Volatile private var socket: SSLSocket? = null
  @Volatile private var outputStream: OutputStream? = null
  @Volatile private var lastInboundAtMs: Long = 0L
  @Volatile private var connectStartedAtMs: Long = 0L
  @Volatile private var serverSendsPings: Boolean = false
  @Volatile private var serverAnswersClientPings: Boolean = false
  @Volatile private var activeAppLinkProbe: String? = null
  @Volatile private var connectedHost: String? = null
  @Volatile private var activeImeCounter: Int = 0
  @Volatile private var activeImeFieldCounter: Int = 0
  @Volatile private var activeTvFieldTextLength: Int = 0
  @Volatile private var lastSyncedFieldCounter: Int = -1
  @Volatile private var lastSyncedText: String = ""
  @Volatile private var lastBatchEditSentAtMs: Long = 0L
  @Volatile private var lastBatchEditFieldCounter: Int = -1
  @Volatile private var lastImeShowRequestAtMs: Long = 0L
  @Volatile private var imeShowPendingAppInfo: Boolean = false
  @Volatile private var lastImeAppPackage: String = ""
  @Volatile var lastLaunchedPackage: String? = null
    private set
  @Volatile var lastServerCertFingerprintSha256: String? = null
    private set
  private val unansweredClientPings = AtomicInteger(0)
  private val pingSequence = AtomicInteger(1)
  private val lastPingSeqSent = AtomicInteger(0)
  private val lastPingSentAtNs = AtomicLong(0L)
  private val sessionGenerationCounter = AtomicLong(0L)
  private val pingPongSignal = java.util.concurrent.atomic.AtomicReference<CompletableDeferred<Boolean>?>(null)

  fun currentSessionGeneration(): Long = sessionGenerationCounter.get()

  fun currentImeFieldCounter(): Int = activeImeFieldCounter

  fun supportsActivePingCheck(): Boolean = serverSendsPings || serverAnswersClientPings

  fun isConnectionHealthy(): Boolean {
    val sock = socket ?: return false
    return !sock.isClosed &&
      sock.isConnected &&
      outputStream != null &&
      _sessionEvent.value is SessionEvent.Connected
  }

  fun millisSinceLastInbound(): Long {
    val last = lastInboundAtMs
    if (last <= 0L) return Long.MAX_VALUE
    return (System.currentTimeMillis() - last).coerceAtLeast(0L)
  }

  fun isStale(maxSilenceMs: Long): Boolean {
    if (!isConnectionHealthy()) return true
    return millisSinceLastInbound() > maxSilenceMs
  }

  internal fun forceLastInboundAgeForTest(ageMs: Long) {
    lastInboundAtMs = System.currentTimeMillis() - ageMs
  }

  suspend fun ensureAliveIfStale(maxSilenceMs: Long, pingTimeoutMs: Long = 350L): Boolean {
    if (!isConnectionHealthy()) return false
    if (!isStale(maxSilenceMs)) return true
    if (!supportsActivePingCheck()) return true
    return pingCheckMutex.withLock {
      if (!isConnectionHealthy()) {
        false
      } else if (!isStale(maxSilenceMs)) {
        true
      } else {
        verifyLivenessWithPing(pingTimeoutMs)
      }
    }
  }

  private var lastSessionHost: String? = null

  suspend fun connect(host: String, port: Int = DEFAULT_REMOTE_PORT) {
    val hadOpenSocket = socket?.let { !it.isClosed } == true
    teardownSessionOnly()
    if (hadOpenSocket) {
      withContext(Dispatchers.IO) {
        delay(85L)
      }
    }
    sessionGenerationCounter.incrementAndGet()
    emitSessionEvent(SessionEvent.Connecting)
    _activeTvAppLabel.value = ""
    _connectionLatencyMs.value = null
    if (lastSessionHost != null && lastSessionHost != host) {
      _volumeState.value = TvVolumeState()
    }
    lastSessionHost = host
    connectStartedAtMs = System.currentTimeMillis()

    val connectSuccess =
      withContext(Dispatchers.IO) {
        var plainSocket: java.net.Socket? = null
        var sslSocket: SSLSocket? = null
        try {
          val tls = certificateManager.createTlsSessionContext(tvHost = host)
          plainSocket =
            WifiNetworkBinder.connectPlainSocketWithFallback(
              context = appContext,
              host = host,
              port = port,
              timeoutMs = CONNECT_TIMEOUT_MS,
            ) { s ->
              s.keepAlive = true
              s.tcpNoDelay = true
              runCatching { s.setPerformancePreferences(0, 2, 1) }
              runCatching { s.trafficClass = 0x10 }
              s.soTimeout = CONNECT_TIMEOUT_MS
            }
          sslSocket =
            (tls.sslContext.socketFactory.createSocket(plainSocket, host, port, true) as SSLSocket).apply {
              useClientMode = true
              keepAlive = true
              tcpNoDelay = true
              runCatching { trafficClass = 0x10 }
              soTimeout = HANDSHAKE_TIMEOUT_MS
              startHandshake()
              soTimeout = socketReadTimeoutMs
            }
          socket = sslSocket
          outputStream = sslSocket.outputStream
          connectedHost = host
          lastServerCertFingerprintSha256 =
            tls.trustManager.capturedServerCertFingerprintSha256
              ?: (sslSocket.session.peerCertificates.firstOrNull() as? java.security.cert.X509Certificate)
                ?.let { runCatching { CertificateManager.computeCertFingerprintSha256(it) }.getOrNull() }
          lastInboundAtMs = System.currentTimeMillis()
          serverSendsPings = false
          serverAnswersClientPings = false
          unansweredClientPings.set(0)
          activeAppLinkProbe = null
          activeImeCounter = 0
          activeImeFieldCounter = 0
          activeTvFieldTextLength = 0
          _tvImeFieldText.value = ""
          _isTvKeyboardOpen.value = false

          val sessionExceptionHandler =
            CoroutineExceptionHandler { _, throwable ->
              if (throwable is VirtualMachineError) throw throwable
            }
          val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + sessionExceptionHandler)
          scope = sessionScope
          readerJob =
            sessionScope.launch {
              runReaderLoop(sslSocket, sessionScope)
            }
          keepaliveJob =
            sessionScope.launch {
              runKeepaliveLoop(sslSocket, sessionScope)
            }
          true
        } catch (e: SSLException) {
          runCatching { sslSocket?.close() }
          runCatching { plainSocket?.close() }
          if (isCertificateOrHandshakeError(e)) {
            emitSessionEvent(
              SessionEvent.PairingRequired(
                reason = "TV requires pairing before remote control access (${e.message ?: "TLS rejected"}).",
                isExplicitTlsRejection = true,
              )
            )
          } else {
            emitSessionEvent(
              SessionEvent.ConnectionLost(
                e.message ?: "TV connection interrupted during handshake.",
              )
            )
          }
          false
        } catch (e: kotlinx.coroutines.CancellationException) {
          runCatching { sslSocket?.close() }
          runCatching { plainSocket?.close() }
          throw e
        } catch (t: Throwable) {
          runCatching { sslSocket?.close() }
          runCatching { plainSocket?.close() }
          if (t is VirtualMachineError) throw t
          emitSessionEvent(
            SessionEvent.Error(t.message ?: "Unable to connect to $host:$port.")
          )
          false
        }
      }

    if (!connectSuccess) {
      cleanupSocketOnly()
    }
  }

  private suspend fun runKeepaliveLoop(sslSocket: SSLSocket, sessionScope: CoroutineScope) {
    while (sessionScope.isActive && !sslSocket.isClosed && socket === sslSocket) {
      delay(keepaliveIntervalMs)
      if (!sessionScope.isActive || sslSocket.isClosed || socket !== sslSocket) break
      if (_sessionEvent.value !is SessionEvent.Connected) continue

      val silentMs = System.currentTimeMillis() - lastInboundAtMs

      // Real Android TV Remote v2 servers send RemotePingRequest every ~5s.
      // When the server drives heartbeats, never spam unsolicited client pings while inbound
      // traffic is flowing; if the TV goes silent for >= keepaliveIntervalMs, probe cleanly
      // so TV sleep/Wi-Fi drop is detected without waiting the full stale timeout.
      if (serverSendsPings) {
        if (
          silentMs >= staleConnectionTimeoutMs ||
          (unansweredClientPings.get() >= MIN_UNANSWERED_PINGS_FOR_STALE &&
            silentMs >= keepaliveIntervalMs * 2)
        ) {
          if (sessionScope.isActive && socket === sslSocket) {
            emitSessionEvent(
              SessionEvent.ConnectionLost("TV heartbeat timed out after ${silentMs}ms of silence.")
            )
            cleanupSocketOnly(expectedSocket = sslSocket)
          }
          break
        }
        if (silentMs >= keepaliveIntervalMs && !sendKeepalivePing(sslSocket)) {
          break
        }
        continue
      }

      // Fallback for servers that do not send server-initiated pings:
      // only probe when the socket has been silent for at least one keepalive interval.
      if (silentMs < keepaliveIntervalMs) {
        continue
      }
      if (
        serverAnswersClientPings &&
        unansweredClientPings.get() >= MIN_UNANSWERED_PINGS_FOR_STALE &&
        silentMs >= staleConnectionTimeoutMs
      ) {
        if (sessionScope.isActive && socket === sslSocket) {
          emitSessionEvent(
            SessionEvent.ConnectionLost("TV did not respond to keepalive heartbeat.")
          )
          cleanupSocketOnly(expectedSocket = sslSocket)
        }
        break
      }

      if (!sendKeepalivePing(sslSocket)) {
        break
      }
    }
  }

  private suspend fun sendKeepalivePing(targetSocket: SSLSocket? = null): Boolean {
    unansweredClientPings.incrementAndGet()
    val seq = pingSequence.getAndIncrement()
    lastPingSeqSent.set(seq)
    lastPingSentAtNs.set(System.nanoTime())
    val ping =
      RemoteMessage.newBuilder()
        .setRemotePingRequest(
          RemotePingRequest.newBuilder()
            .setVal1(seq)
            .build()
        )
        .build()
    return sendRemoteMessage(ping, expectedSocket = targetSocket)
  }

  suspend fun verifyLivenessWithPing(timeoutMs: Long = 500L): Boolean {
    val sock = socket ?: return false
    if (!isConnectionHealthy()) return false
    val signal = CompletableDeferred<Boolean>()
    pingPongSignal.getAndSet(signal)?.complete(false)
    return try {
      val sent = sendKeepalivePing(sock)
      if (!sent) {
        false
      } else {
        withTimeoutOrNull(timeoutMs) { signal.await() } == true
      }
    } finally {
      pingPongSignal.compareAndSet(signal, null)
    }
  }

  private suspend fun runReaderLoop(sslSocket: SSLSocket, sessionScope: CoroutineScope) {
    val input = sslSocket.inputStream
    var hasReceivedMessage = false
    var sentConfigureReply = false
    var repliedToServerSetActive = false
    var negotiatedFeatures = DEFAULT_FEATURE_CODE
    try {
      while (sessionScope.isActive && !sslSocket.isClosed && socket === sslSocket) {
        val frameBytes =
          try {
            DelimitedStreamHelper.readDelimitedBytes(input) ?: break
          } catch (_: SocketTimeoutException) {
            if (!sessionScope.isActive || sslSocket.isClosed || socket !== sslSocket) break
            if (_sessionEvent.value is SessionEvent.Connected) {
              val silentMs = System.currentTimeMillis() - lastInboundAtMs
              if (serverSendsPings) {
                if (
                  silentMs >= staleConnectionTimeoutMs ||
                  (unansweredClientPings.get() >= MIN_UNANSWERED_PINGS_FOR_STALE &&
                    silentMs >= keepaliveIntervalMs * 2)
                ) {
                  throw IOException("TV heartbeat timed out after ${silentMs}ms of silence.")
                }
              } else {
                if (
                  serverAnswersClientPings &&
                  unansweredClientPings.get() >= MIN_UNANSWERED_PINGS_FOR_STALE &&
                  silentMs >= staleConnectionTimeoutMs
                ) {
                  throw IOException("TV connection timed out after ${silentMs}ms without heartbeat.")
                }
              }
            }
            continue
          }

        lastInboundAtMs = System.currentTimeMillis()
        unansweredClientPings.set(0)
        pingPongSignal.getAndSet(null)?.complete(true)
        hasReceivedMessage = true
        val message = RemoteMessage.parseFrom(frameBytes)

        when {
          message.hasRemoteConfigure() -> {
            negotiatedFeatures = negotiateFeatureCode(message.remoteConfigure.code1)
            var configureOk = true
            if (!sentConfigureReply) {
              sentConfigureReply = true
              configureOk = sendConfigureReply(negotiatedFeatures, sslSocket)
            }
            if (!configureOk || socket !== sslSocket) {
              break
            }
            if (_sessionEvent.value != SessionEvent.Connected) {
              if (_connectionLatencyMs.value == null && connectStartedAtMs > 0L) {
                _connectionLatencyMs.value =
                  ((System.currentTimeMillis() - connectStartedAtMs).coerceIn(1L, 9_999L)).toInt()
              }
              emitSessionEvent(SessionEvent.Connected)
            }
          }
          message.hasRemoteSetActive() -> {
            val serverActive = message.remoteSetActive.active
            val negotiatedActive =
              if (serverActive > 0) negotiateFeatureCode(serverActive) else negotiatedFeatures
            var activeOk = true
            if (!repliedToServerSetActive) {
              repliedToServerSetActive = true
              activeOk = sendSetActiveReply(negotiatedActive, sslSocket)
            }
            if (!activeOk || socket !== sslSocket) {
              break
            }
            if (_sessionEvent.value != SessionEvent.Connected) {
              if (_connectionLatencyMs.value == null && connectStartedAtMs > 0L) {
                _connectionLatencyMs.value =
                  ((System.currentTimeMillis() - connectStartedAtMs).coerceIn(1L, 9_999L)).toInt()
              }
              emitSessionEvent(SessionEvent.Connected)
            }
          }
          message.hasRemotePingRequest() -> {
            serverSendsPings = true
            val pingVal = message.remotePingRequest.val1
            val pong =
              RemoteMessage.newBuilder()
                .setRemotePingResponse(
                  RemotePingResponse.newBuilder()
                    .setVal1(pingVal)
                    .build()
                )
                .build()
            sendRemoteMessage(pong, expectedSocket = sslSocket)
          }
          message.hasRemotePingResponse() -> {
            serverAnswersClientPings = true
            unansweredClientPings.set(0)
            val sentAtNs = lastPingSentAtNs.get()
            if (sentAtNs > 0L && message.remotePingResponse.val1 == lastPingSeqSent.get()) {
              val rttMs = ((System.nanoTime() - sentAtNs) / 1_000_000L).coerceIn(1L, 9_999L).toInt()
              _connectionLatencyMs.value = rttMs
            }
          }
          message.hasRemoteImeKeyInject() -> {
            val imeInject = message.remoteImeKeyInject
            val appInfo = imeInject.appInfo
            activeImeCounter = appInfo.counter
            val appPkg = appInfo.appPackage.trim()
            val appLbl = appInfo.label.trim()
            val prevAppPkg = lastImeAppPackage
            if (appPkg.isNotEmpty()) {
              lastImeAppPackage = appPkg
              _activeTvPackage.value = appPkg
              _detectedTvApp.tryEmit(DetectedTvAppSignal(packageName = appPkg, label = appLbl))
            }
            if (appLbl.isNotEmpty()) {
              _activeTvAppLabel.value = appLbl
            }
            if (imeInject.hasTextFieldStatus()) {
              imeShowPendingAppInfo = false
              val wasOpen = _isTvKeyboardOpen.value
              val fieldStatus = imeInject.textFieldStatus
              val prevFieldCounter = activeImeFieldCounter
              activeImeFieldCounter = fieldStatus.counterField
              val tvVal = fieldStatus.value.orEmpty()
              val nowMs = System.currentTimeMillis()
              val isStaleEcho =
                fieldStatus.counterField == lastBatchEditFieldCounter &&
                  (nowMs - lastBatchEditSentAtMs) < 450L &&
                  tvVal != lastSyncedText &&
                  lastSyncedText.startsWith(tvVal)
              if (!isStaleEcho) {
                activeTvFieldTextLength = tvVal.length
                _tvImeFieldText.value = tvVal
                if (prevFieldCounter != fieldStatus.counterField) {
                  lastSyncedFieldCounter = -1
                  lastSyncedText = ""
                }
              }
              _isTvKeyboardOpen.value = true
              if (!wasOpen) {
                _imeShowEvents.tryEmit(
                  ImeShowSignal(
                    fieldCounter = fieldStatus.counterField,
                    appPackage = appPkg,
                    isExplicitShowRequest = false,
                  )
                )
              }
            } else {
              val withinShowGrace =
                imeShowPendingAppInfo &&
                  (System.currentTimeMillis() - lastImeShowRequestAtMs) < 550L &&
                  (appPkg.isEmpty() || prevAppPkg.isEmpty() || appPkg == prevAppPkg)
              if (withinShowGrace) {
                imeShowPendingAppInfo = false
              } else {
                imeShowPendingAppInfo = false
                activeTvFieldTextLength = 0
                _tvImeFieldText.value = ""
                lastSyncedFieldCounter = -1
                lastSyncedText = ""
                _isTvKeyboardOpen.value = false
              }
            }
          }
          message.hasRemoteImeShowRequest() -> {
            val showReq = message.remoteImeShowRequest
            lastImeShowRequestAtMs = System.currentTimeMillis()
            imeShowPendingAppInfo = true
            if (showReq.hasRemoteTextFieldStatus()) {
              val fieldStatus = showReq.remoteTextFieldStatus
              val prevFieldCounter = activeImeFieldCounter
              activeImeFieldCounter = fieldStatus.counterField
              val tvVal = fieldStatus.value.orEmpty()
              activeTvFieldTextLength = tvVal.length
              _tvImeFieldText.value = tvVal
              if (prevFieldCounter != fieldStatus.counterField) {
                lastSyncedFieldCounter = -1
                lastSyncedText = ""
              }
            }
            _isTvKeyboardOpen.value = true
            _imeShowEvents.tryEmit(
              ImeShowSignal(
                fieldCounter = activeImeFieldCounter,
                appPackage = lastImeAppPackage,
                isExplicitShowRequest = true,
              )
            )
          }
          message.hasRemoteStart() -> {
            if (_connectionLatencyMs.value == null && connectStartedAtMs > 0L) {
              _connectionLatencyMs.value =
                ((System.currentTimeMillis() - connectStartedAtMs).coerceIn(1L, 9_999L)).toInt()
            }
            emitSessionEvent(SessionEvent.Connected)
          }
          message.hasRemoteSetVolumeLevel() -> {
            val vol = message.remoteSetVolumeLevel
            _volumeState.value =
              TvVolumeState(
                level = vol.volumeLevel,
                max = vol.volumeMax,
                isMuted = vol.volumeMuted,
                playerModel = vol.playerModel.trim(),
                isAvailable = vol.volumeMax > 0 || vol.volumeMuted || vol.volumeLevel > 0,
              )
          }
          message.hasRemoteError() -> {
            val err = message.remoteError
            if (!err.value) {
              // Server acknowledged with error=false (success); never treat as rejection.
            } else {
              if (err.hasMessage() && err.message.hasRemoteKeyInject()) {
                _keyRejectionEvents.tryEmit(err.message.remoteKeyInject.keyCode)
              }
              val isAppLinkErrorMsg =
                err.hasMessage() && err.message.hasRemoteAppLinkLaunchRequest()
              val echoedLink =
                if (isAppLinkErrorMsg) {
                  err.message.remoteAppLinkLaunchRequest.appLink.trim()
                } else {
                  ""
                }
              val currentProbe = activeAppLinkProbe
              when {
                echoedLink.isNotEmpty() -> {
                  _appLinkErrors.tryEmit(echoedLink)
                  if (currentProbe != null && isAppLinkErrorMsg && !appLinksMatch(echoedLink, currentProbe)) {
                    _appLinkErrors.tryEmit(currentProbe)
                  }
                }
                currentProbe != null -> {
                  // TV rejected the active OTT launch probe without echoing app_link; treat as non-fatal
                  _appLinkErrors.tryEmit(currentProbe)
                }
                _sessionEvent.value is SessionEvent.Connected -> {
                  // Non-fatal command error on an already established session: keep TLS socket open
                }
                else -> {
                  emitSessionEvent(SessionEvent.Error("Remote session error reported by TV."))
                  break
                }
              }
            }
          }
        }
      }
      if (sessionScope.isActive && socket === sslSocket) {
        val prevEvent = _sessionEvent.value
        cleanupSocketOnly(expectedSocket = sslSocket)
        if (!hasReceivedMessage && prevEvent == SessionEvent.Connecting) {
          emitSessionEvent(
            SessionEvent.PairingRequired(
              reason = "TV closed the remote channel before handshake completed.",
              isExplicitTlsRejection = false,
            )
          )
        } else if (
          prevEvent == SessionEvent.Connected ||
          prevEvent == SessionEvent.Connecting
        ) {
          emitSessionEvent(
            SessionEvent.ConnectionLost("TV connection closed while idle or switching devices.")
          )
        }
      }
    } catch (ce: kotlinx.coroutines.CancellationException) {
      throw ce
    } catch (e: SSLException) {
      if (sessionScope.isActive && socket === sslSocket) {
        cleanupSocketOnly(expectedSocket = sslSocket)
        if (isCertificateOrHandshakeError(e)) {
          emitSessionEvent(
            SessionEvent.PairingRequired(
              reason = "Certificate not trusted by TV (${e.message ?: "SSLException"}).",
              isExplicitTlsRejection = true,
            )
          )
        } else {
          emitSessionEvent(
            SessionEvent.ConnectionLost(e.message ?: "TLS connection to TV was interrupted.")
          )
        }
      }
    } catch (t: Throwable) {
      if (t is VirtualMachineError) throw t
      if (sessionScope.isActive && socket === sslSocket) {
        cleanupSocketOnly(expectedSocket = sslSocket)
        emitSessionEvent(
          SessionEvent.ConnectionLost(t.message ?: "Connection to TV was interrupted.")
        )
      }
    } finally {
      cleanupSocketOnly(expectedSocket = sslSocket)
    }
  }

  private suspend fun sendConfigureReply(featureCode: Int, targetSocket: SSLSocket): Boolean {
    val rawModel = Build.MODEL.orEmpty().ifBlank { "Android" }
    val deviceTag =
      runCatching { certificateManager.getClientDeviceTag(connectedHost).take(4) }.getOrDefault("")
    val modelName = if (deviceTag.isNotEmpty()) "$rawModel-$deviceTag" else rawModel
    val vendorName = Build.MANUFACTURER.orEmpty().ifBlank { "Android" }
    val deviceInfo =
      RemoteDeviceInfo.newBuilder()
        .setModel(modelName)
        .setVendor(vendorName)
        .setUnknown1(1)
        .setUnknown2("1")
        .setPackageName("in.yourview.yvtvremote")
        .setAppVersion(com.example.BuildConfig.VERSION_NAME)
        .build()

    val configureReply =
      RemoteMessage.newBuilder()
        .setRemoteConfigure(
          RemoteConfigure.newBuilder()
            .setCode1(featureCode)
            .setDeviceInfo(deviceInfo)
            .build()
        )
        .build()
    return sendRemoteMessage(configureReply, expectedSocket = targetSocket)
  }

  private suspend fun sendSetActiveReply(activeFeatures: Int, targetSocket: SSLSocket): Boolean {
    val setActiveReply =
      RemoteMessage.newBuilder()
        .setRemoteSetActive(
          RemoteSetActive.newBuilder()
            .setActive(activeFeatures)
            .build()
        )
        .build()
    return sendRemoteMessage(setActiveReply, expectedSocket = targetSocket)
  }

  suspend fun sendKey(
    keyCode: RemoteKeyCode,
    direction: RemoteDirection = RemoteDirection.SHORT,
  ): Boolean {
    val message =
      RemoteMessage.newBuilder()
        .setRemoteKeyInject(
          RemoteKeyInject.newBuilder()
            .setKeyCode(keyCode)
            .setDirection(direction)
            .build()
        )
        .build()
    return sendRemoteMessage(message)
  }

  suspend fun launchApp(appLink: String): Boolean {
    val message =
      RemoteMessage.newBuilder()
        .setRemoteAppLinkLaunchRequest(
          RemoteAppLinkLaunchRequest.newBuilder()
            .setAppLink(appLink)
            .build()
        )
        .build()
    return sendRemoteMessage(message)
  }

  suspend fun syncLiveTextInput(text: String): Boolean {
    val fieldCounter = activeImeFieldCounter
    val canDeltaEdit =
      lastSyncedFieldCounter == fieldCounter &&
        activeTvFieldTextLength == lastSyncedText.length &&
        text.isNotEmpty()
    val (editStart, editEnd, editValue) =
      if (canDeltaEdit) {
        var commonPrefix = 0
        val minLen = minOf(lastSyncedText.length, text.length)
        while (commonPrefix < minLen && lastSyncedText[commonPrefix] == text[commonPrefix]) {
          commonPrefix++
        }
        Triple(commonPrefix, lastSyncedText.length, text.substring(commonPrefix))
      } else {
        Triple(0, activeTvFieldTextLength.coerceAtLeast(0), text)
      }
    val editInfo =
      RemoteEditInfo.newBuilder()
        .setInsert(1)
        .setTextFieldStatus(
          RemoteImeObject.newBuilder()
            .setStart(editStart)
            .setEnd(editEnd)
            .setValue(editValue)
            .build()
        )
        .build()
    val batchEdit =
      RemoteImeBatchEdit.newBuilder()
        .setImeCounter(activeImeCounter)
        .setFieldCounter(fieldCounter)
        .addEditInfo(editInfo)
        .build()
    val message =
      RemoteMessage.newBuilder()
        .setRemoteImeBatchEdit(batchEdit)
        .build()
    val sent = sendRemoteMessage(message)
    if (sent) {
      lastBatchEditSentAtMs = System.currentTimeMillis()
      lastBatchEditFieldCounter = fieldCounter
      lastSyncedFieldCounter = fieldCounter
      lastSyncedText = text
      activeTvFieldTextLength = text.length
      _tvImeFieldText.value = text
    }
    return sent
  }

  suspend fun injectDeltaKeycodes(previous: String, next: String): Boolean {
    val normPrev = normalizeForTvKeycodes(previous)
    val normNext = normalizeForTvKeycodes(next)
    if (normPrev == normNext) return true
    var commonPrefix = 0
    val minLen = minOf(normPrev.length, normNext.length)
    while (commonPrefix < minLen && normPrev[commonPrefix] == normNext[commonPrefix]) {
      commonPrefix++
    }
    val deleteCount = normPrev.length - commonPrefix
    repeat(deleteCount) {
      if (!sendKey(RemoteKeyCode.KEYCODE_DEL, RemoteDirection.SHORT)) return false
      if (deleteCount > 1) delay(12L)
    }
    val added = normNext.substring(commonPrefix)
    for (idx in added.indices) {
      val sent = sendCharKey(added[idx])
      if (!sent) return false
      if (added.length > 1 && idx < added.lastIndex) delay(14L)
    }
    return true
  }

  private suspend fun sendCharKey(ch: Char): Boolean {
    val shiftSpec = charToShiftKeyPair(ch)
    if (shiftSpec != null) {
      if (!sendKey(RemoteKeyCode.KEYCODE_SHIFT_LEFT, RemoteDirection.START_LONG)) return false
      delay(8L)
      val pressed = sendKey(shiftSpec, RemoteDirection.SHORT)
      delay(8L)
      sendKey(RemoteKeyCode.KEYCODE_SHIFT_LEFT, RemoteDirection.END_LONG)
      return pressed
    }
    val key = charToRemoteKeyCode(ch) ?: return true
    return sendKey(key, RemoteDirection.SHORT)
  }

  suspend fun sendTextInput(text: String, submitEnter: Boolean = true): Boolean {
    val clean = text.trim()
    if (clean.isEmpty()) return false
    val sentText = syncLiveTextInput(clean)
    if (!sentText) return false
    if (submitEnter) {
      delay(110L)
      sendKey(RemoteKeyCode.KEYCODE_ENTER, RemoteDirection.SHORT)
    }
    return true
  }

  suspend fun sendDirectImeOrKeycodeText(text: String, submitEnter: Boolean = true): Boolean {
    val clean = text.trim()
    if (clean.isEmpty()) return false
    if (_isTvKeyboardOpen.value) {
      return sendTextInput(clean, submitEnter = submitEnter)
    }
    val typed = injectDeltaKeycodes("", clean)
    if (!typed) return false
    if (submitEnter) {
      delay(110L)
      return sendKey(RemoteKeyCode.KEYCODE_ENTER, RemoteDirection.SHORT)
    }
    return true
  }

  private suspend fun sendAppLinkAndAwaitRejection(
    appLink: String,
    errorWaitMs: Long,
  ): Boolean? =
    coroutineScope {
      val trimmedCandidate = appLink.trim()
      val initialPackage = _activeTvPackage.value
      val targetPkg = extractTargetPackageFromAppLink(trimmedCandidate)
      activeAppLinkProbe = trimmedCandidate
      try {
        val resultSignal = CompletableDeferred<Boolean>()
        val errorMonitor =
          launch(start = CoroutineStart.UNDISPATCHED) {
            appLinkErrors.first { appLinksMatch(it, trimmedCandidate) }
            resultSignal.complete(true)
          }
        val switchMonitor =
          launch(start = CoroutineStart.UNDISPATCHED) {
            detectedTvApp.first { signal ->
              val pkg = signal.packageName.trim()
              pkg.isNotEmpty() &&
                ((targetPkg != null && pkg.equals(targetPkg, ignoreCase = true)) ||
                  (initialPackage.isNotEmpty() && !pkg.equals(initialPackage, ignoreCase = true)))
            }
            resultSignal.complete(false)
          }
        val sent = launchApp(appLink)
        if (!sent) {
          errorMonitor.cancel()
          switchMonitor.cancel()
          return@coroutineScope null
        }
        val outcome = withTimeoutOrNull(errorWaitMs) { resultSignal.await() } ?: false
        errorMonitor.cancel()
        switchMonitor.cancel()
        outcome
      } finally {
        if (activeAppLinkProbe == trimmedCandidate) {
          activeAppLinkProbe = null
        }
      }
    }

  suspend fun launchAppWithPlan(
    plan: OttLaunchPlan,
    errorWaitMs: Long = NATIVE_LAUNCH_ERROR_WAIT_MS,
  ): OttLaunchOutcome =
    appLinkLaunchMutex.withLock {
      lastLaunchedPackage = null
      for (candidate in plan.nativeCandidates) {
        val rejected =
          sendAppLinkAndAwaitRejection(candidate, errorWaitMs)
            ?: return@withLock OttLaunchOutcome.FAILED
        if (!rejected) {
          lastLaunchedPackage = extractTargetPackageFromAppLink(candidate)
          return@withLock OttLaunchOutcome.LAUNCHED_NATIVE_APP
        }
      }

      val fallback = plan.browserFallback
      if (!fallback.isNullOrBlank()) {
        val rejected =
          sendAppLinkAndAwaitRejection(
            fallback,
            minOf(errorWaitMs, BROWSER_LAUNCH_ERROR_WAIT_MS),
          )
        return@withLock when (rejected) {
          false -> OttLaunchOutcome.OPENED_IN_BROWSER
          null, true -> OttLaunchOutcome.FAILED
        }
      }

      OttLaunchOutcome.FAILED
    }

  suspend fun launchAppVerified(
    appLink: String,
    errorWaitMs: Long = BROWSER_LAUNCH_ERROR_WAIT_MS,
  ): Boolean? =
    appLinkLaunchMutex.withLock {
      val rejected = sendAppLinkAndAwaitRejection(appLink, errorWaitMs) ?: return@withLock null
      !rejected
    }

  private suspend fun sendRemoteMessage(
    message: RemoteMessage,
    expectedSocket: SSLSocket? = null,
  ): Boolean =
    withContext(Dispatchers.IO) {
      writeMutex.withLock {
        val sock = socket
        val out = outputStream
        if (expectedSocket != null && sock !== expectedSocket) {
          return@withLock false
        }
        if (expectedSocket == null && _sessionEvent.value !is SessionEvent.Connected) {
          return@withLock false
        }
        if (out == null || sock == null || sock.isClosed || !sock.isConnected) {
          if (_sessionEvent.value is SessionEvent.Connected) {
            emitSessionEvent(SessionEvent.ConnectionLost("Remote socket disconnected."))
          }
          if (sock != null) {
            cleanupSocketOnly(expectedSocket = sock)
          }
          return@withLock false
        }
        try {
          DelimitedStreamHelper.writeMessage(out, message)
          true
        } catch (ce: kotlinx.coroutines.CancellationException) {
          throw ce
        } catch (e: SSLException) {
          emitSessionEvent(
            if (isCertificateOrHandshakeError(e)) {
              SessionEvent.PairingRequired(
                "Certificate rejected by TV (${e.message ?: "SSLException"}). Starting pairing..."
              )
            } else {
              SessionEvent.ConnectionLost(e.message ?: "TLS session interrupted.")
            }
          )
          cleanupSocketOnly(expectedSocket = sock)
          false
        } catch (e: Exception) {
          emitSessionEvent(
            SessionEvent.ConnectionLost(e.message ?: "Failed to send command to TV.")
          )
          cleanupSocketOnly(expectedSocket = sock)
          false
        }
      }
    }

  private fun teardownSessionOnly() {
    keepaliveJob?.cancel()
    keepaliveJob = null
    readerJob?.cancel()
    readerJob = null
    scope?.cancel()
    scope = null
    cleanupSocketOnly()
  }

  fun disconnect() {
    teardownSessionOnly()
    _activeTvAppLabel.value = ""
    _activeTvPackage.value = ""
    _volumeState.value = TvVolumeState()
    emitSessionEvent(SessionEvent.Disconnected)
  }

  private fun cleanupSocketOnly(expectedSocket: SSLSocket? = null) {
    val current = socket
    if (expectedSocket != null && current !== expectedSocket) {
      return
    }
    activeAppLinkProbe = null
    activeImeCounter = 0
    activeImeFieldCounter = 0
    activeTvFieldTextLength = 0
    lastSyncedFieldCounter = -1
    lastSyncedText = ""
    lastBatchEditSentAtMs = 0L
    lastBatchEditFieldCounter = -1
    lastImeShowRequestAtMs = 0L
    imeShowPendingAppInfo = false
    lastImeAppPackage = ""
    _activeTvPackage.value = ""
    _tvImeFieldText.value = ""
    _isTvKeyboardOpen.value = false
    pingPongSignal.getAndSet(null)?.complete(false)
    _connectionLatencyMs.value = null
    lastPingSentAtNs.set(0L)
    outputStream = null
    try {
      current?.close()
    } catch (_: Exception) {
    }
    socket = null
  }

  companion object {
    const val DEFAULT_REMOTE_PORT = 6466
    const val NATIVE_LAUNCH_ERROR_WAIT_MS = 650L
    const val BROWSER_LAUNCH_ERROR_WAIT_MS = 500L
    const val DEFAULT_KEEPALIVE_INTERVAL_MS = 12_000L
    const val DEFAULT_SOCKET_READ_TIMEOUT_MS = 16_000
    const val DEFAULT_STALE_CONNECTION_TIMEOUT_MS = 30_000L
    private const val MIN_UNANSWERED_PINGS_FOR_STALE = 2
    const val DEFAULT_FEATURE_CODE = 622
    const val FEATURE_CODE_FULL = 639
    private const val CONNECT_TIMEOUT_MS = 2_800
    private const val HANDSHAKE_TIMEOUT_MS = 6_500
    private val eventSequence = AtomicLong(1L)

    private fun nextEventId(): Long = eventSequence.getAndIncrement()

    internal fun normalizeForTvKeycodes(raw: String): String =
      buildString(raw.length) {
        for (ch in raw) {
          when (ch) {
            '’', '‘', '‛' -> append('\'')
            '“', '”', '„' -> append('"')
            '–', '—', '−' -> append('-')
            '…' -> append("...")
            '\u00A0' -> append(' ')
            else -> append(ch)
          }
        }
      }

    internal fun charToShiftKeyPair(ch: Char): RemoteKeyCode? =
      when (ch) {
        in 'A'..'Z' -> charToRemoteKeyCode(ch.lowercaseChar())
        ':' -> RemoteKeyCode.KEYCODE_SEMICOLON
        '?' -> RemoteKeyCode.KEYCODE_SLASH
        '&' -> RemoteKeyCode.KEYCODE_7
        '_' -> RemoteKeyCode.KEYCODE_MINUS
        '!' -> RemoteKeyCode.KEYCODE_1
        '$' -> RemoteKeyCode.KEYCODE_4
        '%' -> RemoteKeyCode.KEYCODE_5
        '~' -> RemoteKeyCode.KEYCODE_GRAVE
        '"' -> RemoteKeyCode.KEYCODE_APOSTROPHE
        '(' -> RemoteKeyCode.KEYCODE_9
        ')' -> RemoteKeyCode.KEYCODE_0
        '^' -> RemoteKeyCode.KEYCODE_6
        '<' -> RemoteKeyCode.KEYCODE_COMMA
        '>' -> RemoteKeyCode.KEYCODE_PERIOD
        '{' -> RemoteKeyCode.KEYCODE_LEFT_BRACKET
        '}' -> RemoteKeyCode.KEYCODE_RIGHT_BRACKET
        '|' -> RemoteKeyCode.KEYCODE_BACKSLASH
        else -> null
      }

    internal fun charToRemoteKeyCode(ch: Char): RemoteKeyCode? =
      when (ch.lowercaseChar()) {
        'a' -> RemoteKeyCode.KEYCODE_A
        'b' -> RemoteKeyCode.KEYCODE_B
        'c' -> RemoteKeyCode.KEYCODE_C
        'd' -> RemoteKeyCode.KEYCODE_D
        'e' -> RemoteKeyCode.KEYCODE_E
        'f' -> RemoteKeyCode.KEYCODE_F
        'g' -> RemoteKeyCode.KEYCODE_G
        'h' -> RemoteKeyCode.KEYCODE_H
        'i' -> RemoteKeyCode.KEYCODE_I
        'j' -> RemoteKeyCode.KEYCODE_J
        'k' -> RemoteKeyCode.KEYCODE_K
        'l' -> RemoteKeyCode.KEYCODE_L
        'm' -> RemoteKeyCode.KEYCODE_M
        'n' -> RemoteKeyCode.KEYCODE_N
        'o' -> RemoteKeyCode.KEYCODE_O
        'p' -> RemoteKeyCode.KEYCODE_P
        'q' -> RemoteKeyCode.KEYCODE_Q
        'r' -> RemoteKeyCode.KEYCODE_R
        's' -> RemoteKeyCode.KEYCODE_S
        't' -> RemoteKeyCode.KEYCODE_T
        'u' -> RemoteKeyCode.KEYCODE_U
        'v' -> RemoteKeyCode.KEYCODE_V
        'w' -> RemoteKeyCode.KEYCODE_W
        'x' -> RemoteKeyCode.KEYCODE_X
        'y' -> RemoteKeyCode.KEYCODE_Y
        'z' -> RemoteKeyCode.KEYCODE_Z
        '0' -> RemoteKeyCode.KEYCODE_0
        '1' -> RemoteKeyCode.KEYCODE_1
        '2' -> RemoteKeyCode.KEYCODE_2
        '3' -> RemoteKeyCode.KEYCODE_3
        '4' -> RemoteKeyCode.KEYCODE_4
        '5' -> RemoteKeyCode.KEYCODE_5
        '6' -> RemoteKeyCode.KEYCODE_6
        '7' -> RemoteKeyCode.KEYCODE_7
        '8' -> RemoteKeyCode.KEYCODE_8
        '9' -> RemoteKeyCode.KEYCODE_9
        ' ' -> RemoteKeyCode.KEYCODE_SPACE
        '-' -> RemoteKeyCode.KEYCODE_MINUS
        '.' -> RemoteKeyCode.KEYCODE_PERIOD
        ',' -> RemoteKeyCode.KEYCODE_COMMA
        '/' -> RemoteKeyCode.KEYCODE_SLASH
        '@' -> RemoteKeyCode.KEYCODE_AT
        '+' -> RemoteKeyCode.KEYCODE_PLUS
        '=' -> RemoteKeyCode.KEYCODE_EQUALS
        ';' -> RemoteKeyCode.KEYCODE_SEMICOLON
        '\'' -> RemoteKeyCode.KEYCODE_APOSTROPHE
        '\\' -> RemoteKeyCode.KEYCODE_BACKSLASH
        '[' -> RemoteKeyCode.KEYCODE_LEFT_BRACKET
        ']' -> RemoteKeyCode.KEYCODE_RIGHT_BRACKET
        '`' -> RemoteKeyCode.KEYCODE_GRAVE
        '*' -> RemoteKeyCode.KEYCODE_STAR
        '#' -> RemoteKeyCode.KEYCODE_POUND
        '\n' -> RemoteKeyCode.KEYCODE_ENTER
        else -> null
      }

    internal fun appLinksMatch(a: String, b: String): Boolean {
      val cleanA = a.trim().trimEnd('/')
      val cleanB = b.trim().trimEnd('/')
      return cleanA.equals(cleanB, ignoreCase = true)
    }

    internal fun extractTargetPackageFromAppLink(appLink: String): String? {
      val trimmed = appLink.trim()
      if (trimmed.isEmpty()) return null
      val intentPkg = Regex("""(?:^|;)package=([a-zA-Z0-9_.]+)(?:;|$)""").find(trimmed)?.groupValues?.getOrNull(1)
      if (!intentPkg.isNullOrBlank()) return intentPkg
      if (trimmed.startsWith("market://", ignoreCase = true)) {
        val idParam = Regex("""[?&]id=([a-zA-Z0-9_.]+)""").find(trimmed)?.groupValues?.getOrNull(1)
        if (!idParam.isNullOrBlank()) return idParam
      }
      return null
    }

    fun negotiateFeatureCode(serverFeatureCode: Int): Int {
      if (serverFeatureCode <= 0) return DEFAULT_FEATURE_CODE
      val intersection = serverFeatureCode and FEATURE_CODE_FULL
      return if (intersection > 0) intersection else DEFAULT_FEATURE_CODE
    }

    fun isCertificateOrHandshakeError(error: SSLException): Boolean {
      val chainMessages =
        buildString {
          var current: Throwable? = error
          var depth = 0
          while (current != null && depth < 5) {
            append(' ')
            append(current.message?.uppercase().orEmpty())
            current = current.cause
            depth++
          }
        }
      val hasExplicitTlsAlert =
        chainMessages.contains("CERTIFICATE_UNKNOWN") ||
          chainMessages.contains("BAD_CERTIFICATE") ||
          chainMessages.contains("UNKNOWN_CA") ||
          chainMessages.contains("CERTIFICATE_REQUIRED") ||
          chainMessages.contains("CERTIFICATE_REVOKED") ||
          chainMessages.contains("CERTIFICATE_EXPIRED") ||
          chainMessages.contains("SSLV3_ALERT") ||
          chainMessages.contains("TLSV1_ALERT") ||
          chainMessages.contains("HANDSHAKE_FAILURE") ||
          chainMessages.contains("ALERT")
      if (hasExplicitTlsAlert) return true

      // Transient network/socket resets (common when a second device takes over the TV slot)
      // must NOT trigger a pairing code prompt even when wrapped in SSLHandshakeException.
      val isTransientTransportFailure =
        chainMessages.contains("CONNECTION RESET") ||
          chainMessages.contains("BROKEN PIPE") ||
          chainMessages.contains("CONNECTION ABORT") ||
          chainMessages.contains("SOCKET CLOSED") ||
          chainMessages.contains("TIMED OUT") ||
          chainMessages.contains("CONNECTION CLOSED BY PEER") ||
          chainMessages.contains("REMOTE HOST TERMINATED") ||
          chainMessages.contains("REMOTE HOST CLOSED") ||
          chainMessages.contains("CLOSED CONNECTION") ||
          chainMessages.contains("EOF") ||
          error.cause is SocketTimeoutException ||
          error.cause is java.io.EOFException ||
          error.cause is java.net.SocketException
      if (isTransientTransportFailure) return false

      return error is SSLHandshakeException || chainMessages.contains("HANDSHAKE")
    }
  }
}
