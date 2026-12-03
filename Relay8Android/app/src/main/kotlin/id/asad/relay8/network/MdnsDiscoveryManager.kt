package id.asad.relay8.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import id.asad.relay8.data.DiscoveredLanDevice
import java.net.Inet4Address
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class MdnsDiscoveryManager(context: Context) {
  private val appContext = context.applicationContext
  private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
  private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)

  private var multicastLock: WifiManager.MulticastLock? = null
  private var discoveryListener: NsdManager.DiscoveryListener? = null

  private val _discoveredDevices = MutableStateFlow<Map<String, DiscoveredLanDevice>>(emptyMap())
  val discoveredDevices: StateFlow<Map<String, DiscoveredLanDevice>> = _discoveredDevices.asStateFlow()

  companion object {
    private const val SERVICE_TYPE = "_relay8._tcp."
  }

  init {
    scope.launch {
      for (serviceInfo in resolveQueue) {
        resolveSingle(serviceInfo)
      }
    }
  }

  fun startDiscovery() {
    if (discoveryListener != null) return

    try {
      if (multicastLock == null) {
        multicastLock = wifiManager.createMulticastLock("relay8_mdns_lock").apply {
          setReferenceCounted(false)
        }
      }
      multicastLock?.acquire()
    } catch (_: Exception) {
    }

    val listener = object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(regType: String) {}
      override fun onServiceFound(service: NsdServiceInfo) {
        resolveQueue.trySend(service)
      }
      override fun onServiceLost(service: NsdServiceInfo) {}
      override fun onDiscoveryStopped(serviceType: String) {}
      override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
        stopDiscovery()
      }
      override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
        stopDiscovery()
      }
    }

    discoveryListener = listener
    try {
      nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    } catch (_: Exception) {
      discoveryListener = null
    }
  }

  fun stopDiscovery() {
    discoveryListener?.let { listener ->
      try {
        nsdManager.stopServiceDiscovery(listener)
      } catch (_: Exception) {
      }
    }
    discoveryListener = null
    try {
      if (multicastLock?.isHeld == true) {
        multicastLock?.release()
      }
    } catch (_: Exception) {
    }
  }

  @Suppress("DEPRECATION")
  private suspend fun resolveSingle(serviceInfo: NsdServiceInfo) {
    val resolved = suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
      try {
        nsdManager.resolveService(
          serviceInfo,
          object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
              if (cont.isActive) cont.resume(null)
            }
            override fun onServiceResolved(info: NsdServiceInfo) {
              if (cont.isActive) cont.resume(info)
            }
          }
        )
      } catch (_: Exception) {
        if (cont.isActive) cont.resume(null)
      }
    } ?: return

    val hostAddress = extractIpv4(resolved) ?: return
    val attrId = resolved.attributes["id"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
    val attrName = resolved.attributes["name"]?.toString(Charsets.UTF_8)?.trim().orEmpty()

    val devId = attrId.ifBlank { resolved.serviceName.lowercase() }
    val devName = attrName.ifBlank { resolved.serviceName }

    val entry = DiscoveredLanDevice(
      id = devId.lowercase(),
      name = devName,
      ip = hostAddress,
    )
    _discoveredDevices.update { prev -> prev + (entry.id to entry) }
  }

  @Suppress("DEPRECATION")
  private fun extractIpv4(info: NsdServiceInfo): String? {
    val addr = info.host
    if (addr is Inet4Address) {
      return addr.hostAddress
    }
    return addr?.hostAddress?.takeIf { !it.contains(':') }
  }
}
