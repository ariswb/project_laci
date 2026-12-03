package id.asad.relay8.network

import id.asad.relay8.data.DeviceLiveStatus
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object RelayApiClient {

  suspend fun fetchStatus(ip: String): Result<DeviceLiveStatus> = withContext(Dispatchers.IO) {
    runCatching {
      val body = request(ip = ip, path = "/api/status", method = "GET", jsonBody = null)
      parseStatus(ip, body)
    }
  }

  suspend fun setRelay(
    ip: String,
    channel: Int,
    on: Boolean,
    pulseMs: Long = 0L,
  ): Result<DeviceLiveStatus> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject().apply {
        put("ch", channel)
        put("on", on)
        if (pulseMs > 0L) {
          put("pulseMs", pulseMs)
        }
      }.toString()
      val body = request(ip = ip, path = "/api/relay", method = "POST", jsonBody = payload)
      parseStatus(ip, body)
    }
  }

  suspend fun pulseRelay(
    ip: String,
    channel: Int,
    durationMs: Long,
  ): Result<DeviceLiveStatus> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject().apply {
        put("ch", channel)
        put("ms", durationMs)
      }.toString()
      val body = request(ip = ip, path = "/api/pulse", method = "POST", jsonBody = payload)
      parseStatus(ip, body)
    }
  }

  suspend fun setAllRelays(ip: String, on: Boolean): Result<DeviceLiveStatus> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject().apply {
        put("on", on)
      }.toString()
      val body = request(ip = ip, path = "/api/relay/all", method = "POST", jsonBody = payload)
      parseStatus(ip, body)
    }
  }

  suspend fun resetDeviceWifi(ip: String): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      request(ip = ip, path = "/api/wifi/reset", method = "POST", jsonBody = "{}")
      Unit
    }
  }

  private fun request(ip: String, path: String, method: String, jsonBody: String?): String {
    val cleanHost = ip.trim().removePrefix("http://").removeSuffix("/")
    val url = URL("http://$cleanHost$path")
    val conn = (url.openConnection() as HttpURLConnection).apply {
      requestMethod = method
      connectTimeout = 2500
      readTimeout = 3500
      useCaches = false
      if (jsonBody != null) {
        doOutput = true
        setRequestProperty("Content-Type", "application/json; charset=utf-8")
      }
    }
    try {
      if (jsonBody != null) {
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
          writer.write(jsonBody)
          writer.flush()
        }
      }
      val code = conn.responseCode
      val stream = if (code in 200..299) conn.inputStream else conn.errorStream
      val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
      if (code !in 200..299) {
        throw IllegalStateException("HTTP $code: $text")
      }
      return text
    } finally {
      conn.disconnect()
    }
  }

  private fun parseStatus(fallbackIp: String, jsonText: String): DeviceLiveStatus {
    val obj = JSONObject(jsonText)
    val relaysArr = obj.optJSONArray("relays")
    val remArr = obj.optJSONArray("remainingMs")
    val relays = List(8) { idx -> relaysArr?.optBoolean(idx, false) ?: false }
    val remaining = List(8) { idx -> remArr?.optLong(idx, 0L) ?: 0L }
    return DeviceLiveStatus(
      online = true,
      ip = obj.optString("ip", fallbackIp).ifBlank { fallbackIp },
      ssid = obj.optString("ssid", ""),
      rssi = obj.optInt("rssi", 0),
      sensor19Connected = obj.optBoolean("sensor19", false),
      relays = relays,
      remainingMs = remaining,
    )
  }
}
