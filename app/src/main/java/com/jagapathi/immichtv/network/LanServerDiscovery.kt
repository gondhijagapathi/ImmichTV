package com.jagapathi.immichtv.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.jagapathi.immichtv.model.ImmichPingResponseDto
import com.jagapathi.immichtv.model.ImmichServerVersionDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** An Immich server discovered and verified on the local network. */
data class DiscoveredServer(
    val name: String,
    val url: String,
    val version: String? = null
)

/** Discovers reachable Immich servers on the TV's local network. */
interface ServerDiscovery {
    fun discover(): Flow<DiscoveredServer>
}

/**
 * Discovers LAN Immich instances using Android's built-in mDNS/DNS-SD ([NsdManager]) across
 * `_immich._tcp.`, `_http._tcp.`, and `_https._tcp.`, plus a fast-path probe for `immich.local`.
 * Every candidate is verified via `GET /api/server/ping` (`{"res":"pong"}`) before being emitted.
 */
class NsdServerDiscovery(
    private val context: Context,
    baseOkHttpClient: OkHttpClient
) : ServerDiscovery {

    private val probeClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(PROBE_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(PROBE_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(PROBE_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(PROBE_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    override fun discover(): Flow<DiscoveredServer> = callbackFlow {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val stateLock = Any()
        var isClosed = false
        var registeredCallbacksCount = 0
        var registeredPriorityCallbacksCount = 0
        val activeDiscoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
        val activeInfoCallbacks = mutableSetOf<Any>()

        val seenUrls = Collections.synchronizedSet(mutableSetOf<String>())
        val probeCount = AtomicInteger(0)
        val priorityProbeCount = AtomicInteger(0)
        val probeSemaphore = Semaphore(MAX_CONCURRENT_PROBES)
        val legacyResolveMutex = Mutex()

        fun probeCandidate(displayName: String, url: String, priority: Boolean = false) {
            if (!seenUrls.add(url)) return
            val allowed = if (priority) {
                priorityProbeCount.incrementAndGet() <= MAX_PRIORITY_PROBES
            } else {
                probeCount.incrementAndGet() <= MAX_CANDIDATE_PROBES
            }
            if (!allowed) return
            launch(Dispatchers.IO) {
                probeSemaphore.withPermit {
                    val discovered = probeImmichServer(displayName, url)
                    if (discovered != null) {
                        trySend(discovered)
                    }
                }
            }
        }

        // Fast path for home servers reachable at immich.local without an advertised HTTP SRV record.
        // OkHttp's callTimeout bounds DNS + connect + read cleanly without blocking an IO thread past timeout.
        probeCandidate("immich.local", "http://immich.local:2283", priority = true)

        if (nsdManager != null) {
            val executor = Dispatchers.IO.asExecutor()
            for (serviceType in SERVICE_TYPES) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String) = Unit

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        val name = serviceInfo.serviceName.orEmpty().ifBlank { "Immich" }
                        val isPriority = serviceType == SERVICE_TYPE_IMMICH
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            val callback = object : NsdManager.ServiceInfoCallback {
                                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                                    synchronized(stateLock) { activeInfoCallbacks.remove(this) }
                                }

                                override fun onServiceUpdated(resolved: NsdServiceInfo) {
                                    // Android 14+ delivers incremental mDNS updates (e.g. empty or link-local
                                    // IPv6 before the IPv4 A record arrives); stay registered until usable.
                                    val address = pickBestAddress(resolved.hostAddresses) ?: return
                                    val port = resolved.port
                                    if (port <= 0) return
                                    val host = address.hostAddress?.substringBefore('%') ?: return
                                    synchronized(stateLock) { activeInfoCallbacks.remove(this) }
                                    try {
                                        nsdManager.unregisterServiceInfoCallback(this)
                                    } catch (_: Exception) {
                                    }
                                    val isHttps = serviceType == SERVICE_TYPE_HTTPS || port == 443
                                    probeCandidate(name, buildCandidateUrl(host, port, isHttps), priority = isPriority)
                                }

                                override fun onServiceLost() = Unit
                                override fun onServiceInfoCallbackUnregistered() {
                                    synchronized(stateLock) { activeInfoCallbacks.remove(this) }
                                }
                            }
                            val shouldRegister = synchronized(stateLock) {
                                if (isClosed) {
                                    false
                                } else if (isPriority) {
                                    if (registeredPriorityCallbacksCount >= MAX_PRIORITY_CALLBACKS) {
                                        false
                                    } else {
                                        registeredPriorityCallbacksCount++
                                        activeInfoCallbacks.add(callback)
                                        true
                                    }
                                } else if (registeredCallbacksCount >= MAX_SERVICE_CALLBACKS) {
                                    false
                                } else {
                                    registeredCallbacksCount++
                                    activeInfoCallbacks.add(callback)
                                    true
                                }
                            }
                            if (!shouldRegister) return
                            try {
                                nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback)
                            } catch (e: Exception) {
                                synchronized(stateLock) { activeInfoCallbacks.remove(callback) }
                                Log.d(TAG, "Skipping NSD callback registration for $name", e)
                            }
                        } else {
                            val capacityExceeded = if (isPriority) {
                                priorityProbeCount.get() >= MAX_PRIORITY_PROBES
                            } else {
                                probeCount.get() >= MAX_CANDIDATE_PROBES
                            }
                            if (capacityExceeded) return
                            launch(Dispatchers.IO) {
                                if (!isPriority && probeCount.get() >= MAX_CANDIDATE_PROBES) return@launch
                                if (isPriority && priorityProbeCount.get() >= MAX_PRIORITY_PROBES) return@launch
                                legacyResolveMutex.withLock {
                                    val closedNow = synchronized(stateLock) { isClosed }
                                    val fullNow = if (isPriority) {
                                        priorityProbeCount.get() >= MAX_PRIORITY_PROBES
                                    } else {
                                        probeCount.get() >= MAX_CANDIDATE_PROBES
                                    }
                                    if (closedNow || fullNow) return@withLock
                                    resolveLegacy(nsdManager, serviceInfo)?.let { resolved ->
                                        @Suppress("DEPRECATION")
                                        val address = resolved.host?.let { pickBestAddress(listOf(it)) } ?: return@let
                                        val port = resolved.port
                                        if (port <= 0) return@let
                                        val host = address.hostAddress?.substringBefore('%') ?: return@let
                                        val isHttps = serviceType == SERVICE_TYPE_HTTPS || port == 443
                                        probeCandidate(name, buildCandidateUrl(host, port, isHttps), priority = isPriority)
                                    }
                                }
                            }
                        }
                    }

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                        Log.d(TAG, "NSD startDiscoveryFailed($serviceType): $errorCode")
                    }

                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                }

                val canStart = synchronized(stateLock) {
                    if (isClosed) {
                        false
                    } else {
                        activeDiscoveryListeners.add(listener)
                        true
                    }
                }
                if (!canStart) break
                try {
                    nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                } catch (e: Exception) {
                    synchronized(stateLock) { activeDiscoveryListeners.remove(listener) }
                    Log.w(TAG, "Couldn't start NSD discovery for $serviceType", e)
                }
            }
        }

        // Automatically stop discovery after a bounded window so multicast sockets don't stay open.
        launch {
            delay(DISCOVERY_TIMEOUT_MS)
            close()
        }

        awaitClose {
            val listenersSnapshot: List<NsdManager.DiscoveryListener>
            val callbacksSnapshot: List<Any>
            synchronized(stateLock) {
                isClosed = true
                listenersSnapshot = activeDiscoveryListeners.toList()
                callbacksSnapshot = activeInfoCallbacks.toList()
                activeDiscoveryListeners.clear()
                activeInfoCallbacks.clear()
            }
            if (nsdManager != null) {
                for (listener in listenersSnapshot) {
                    try {
                        nsdManager.stopServiceDiscovery(listener)
                    } catch (_: Exception) {
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    for (callback in callbacksSnapshot) {
                        try {
                            nsdManager.unregisterServiceInfoCallback(callback as NsdManager.ServiceInfoCallback)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveLegacy(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): NsdServiceInfo? = withTimeoutOrNull(LEGACY_RESOLVE_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            try {
                nsdManager.resolveService(
                    serviceInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            if (cont.isActive) cont.resumeWith(Result.success(null))
                        }

                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            if (cont.isActive) cont.resumeWith(Result.success(resolved))
                        }
                    }
                )
            } catch (_: Exception) {
                if (cont.isActive) cont.resumeWith(Result.success(null))
            }
        }
    }

    private suspend fun probeImmichServer(displayName: String, url: String): DiscoveredServer? =
        withContext(Dispatchers.IO) {
            try {
                val pingRequest = Request.Builder()
                    .url("${ImmichApiService.apiBaseUrl(url)}/server/ping")
                    .get()
                    .build()
                val isImmich = probeClient.newCall(pingRequest).execute().use { response ->
                    if (!response.isSuccessful) return@use false
                    // Cap response body size so random LAN HTTP servers can't exhaust memory.
                    val body = response.peekBody(MAX_PROBE_RESPONSE_BYTES).string()
                    val dto = runCatching { json.decodeFromString<ImmichPingResponseDto>(body) }.getOrNull()
                    dto?.res.equals("pong", ignoreCase = true)
                }
                if (!isImmich) return@withContext null

                val version = runCatching {
                    val versionRequest = Request.Builder()
                        .url("${ImmichApiService.apiBaseUrl(url)}/server/version")
                        .get()
                        .build()
                    probeClient.newCall(versionRequest).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        val body = response.peekBody(MAX_PROBE_RESPONSE_BYTES).string()
                        json.decodeFromString<ImmichServerVersionDto>(body).formatted()
                    }
                }.getOrNull()

                DiscoveredServer(name = displayName, url = url, version = version)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    companion object {
        private const val TAG = "NsdServerDiscovery"
        private const val SERVICE_TYPE_IMMICH = "_immich._tcp."
        private const val SERVICE_TYPE_HTTP = "_http._tcp."
        private const val SERVICE_TYPE_HTTPS = "_https._tcp."
        private val SERVICE_TYPES = listOf(SERVICE_TYPE_IMMICH, SERVICE_TYPE_HTTP, SERVICE_TYPE_HTTPS)

        internal const val DISCOVERY_TIMEOUT_MS = 10_000L
        private const val LEGACY_RESOLVE_TIMEOUT_MS = 2_000L
        private const val PROBE_CONNECT_TIMEOUT_MS = 2_000L
        private const val PROBE_READ_TIMEOUT_MS = 2_500L
        private const val PROBE_CALL_TIMEOUT_MS = 3_000L
        private const val MAX_CONCURRENT_PROBES = 4
        private const val MAX_CANDIDATE_PROBES = 24
        private const val MAX_PRIORITY_PROBES = 8
        private const val MAX_SERVICE_CALLBACKS = 48
        private const val MAX_PRIORITY_CALLBACKS = 16
        private const val MAX_PROBE_RESPONSE_BYTES = 4_096L

        /** Formats a discovered host and port into a normalized http(s) URL, bracketing IPv6 literals. */
        internal fun buildCandidateUrl(host: String, port: Int, isHttps: Boolean): String {
            val scheme = if (isHttps) "https" else "http"
            val trimmed = host.trim().trimEnd('.')
            val formattedHost = if (':' in trimmed && !trimmed.startsWith('[')) "[$trimmed]" else trimmed
            val isDefaultPort = (isHttps && port == 443) || (!isHttps && port == 80)
            return if (isDefaultPort) "$scheme://$formattedHost" else "$scheme://$formattedHost:$port"
        }

        /** Prefers site-local IPv4 over generic IPv4 over global/ULA IPv6, excluding link-local IPv6. */
        internal fun pickBestAddress(addresses: List<InetAddress>): InetAddress? {
            if (addresses.isEmpty()) return null
            val usable = addresses.filterNot { addr ->
                addr.isLoopbackAddress ||
                    addr.isAnyLocalAddress ||
                    (addr is Inet6Address && addr.isLinkLocalAddress)
            }
            if (usable.isEmpty()) return null
            return usable.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?: usable.firstOrNull { it is Inet4Address }
                ?: usable.firstOrNull { it is Inet6Address }
                ?: usable.first()
        }
    }
}
