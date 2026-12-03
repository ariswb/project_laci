package id.asad.relay8.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class DevicePrefsRepository(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences("relay8_devices", Context.MODE_PRIVATE)

  private val _devices = MutableStateFlow(loadFromDisk())
  val devices: StateFlow<List<SavedDevice>> = _devices.asStateFlow()

  companion object {
    @Volatile private var instance: DevicePrefsRepository? = null

    fun getInstance(context: Context): DevicePrefsRepository {
      return instance ?: synchronized(this) {
        instance ?: DevicePrefsRepository(context).also { instance = it }
      }
    }
  }

  fun upsertDevice(id: String, name: String, ip: String) {
    val current = _devices.value.toMutableList()
    val idx = current.indexOfFirst { it.id.equals(id, ignoreCase = true) }
    if (idx >= 0) {
      val existing = current[idx]
      current[idx] = existing.copy(
        name = if (name.isNotBlank()) name else existing.name,
        lastIp = if (ip.isNotBlank()) ip else existing.lastIp,
      )
    } else {
      current.add(
        SavedDevice(
          id = id.lowercase(),
          name = name.ifBlank { id.uppercase() },
          lastIp = ip,
        )
      )
    }
    saveToDisk(current)
  }

  fun updateLastIp(id: String, ip: String) {
    if (ip.isBlank()) return
    val current = _devices.value.toMutableList()
    val idx = current.indexOfFirst { it.id.equals(id, ignoreCase = true) }
    if (idx >= 0 && current[idx].lastIp != ip) {
      current[idx] = current[idx].copy(lastIp = ip)
      saveToDisk(current)
    }
  }

  fun updateChannelSetting(deviceId: String, channelIndex: Int, newLabel: String, pulseSec: Int) {
    if (channelIndex !in 0..7) return
    val current = _devices.value.toMutableList()
    val idx = current.indexOfFirst { it.id.equals(deviceId, ignoreCase = true) }
    if (idx < 0) return

    val dev = current[idx]
    val labels = dev.channelNames.toMutableList()
    val pulses = dev.defaultPulseSec.toMutableList()
    labels[channelIndex] = newLabel.ifBlank { "Relay ${channelIndex + 1}" }
    pulses[channelIndex] = pulseSec.coerceIn(1, 3600)

    current[idx] = dev.copy(channelNames = labels, defaultPulseSec = pulses)
    saveToDisk(current)
  }

  fun updateSensorName(deviceId: String, newSensorName: String) {
    val current = _devices.value.toMutableList()
    val idx = current.indexOfFirst { it.id.equals(deviceId, ignoreCase = true) }
    if (idx < 0) return
    current[idx] = current[idx].copy(sensorName = newSensorName.ifBlank { "Sensor GPIO 19" })
    saveToDisk(current)
  }

  fun removeDevice(deviceId: String) {
    val updated = _devices.value.filterNot { it.id.equals(deviceId, ignoreCase = true) }
    saveToDisk(updated)
  }

  private fun loadFromDisk(): List<SavedDevice> {
    val raw = prefs.getString("devices_json", null) ?: return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          val namesArr = obj.optJSONArray("channelNames")
          val pulseArr = obj.optJSONArray("defaultPulseSec")
          val names = List(8) { ch ->
            namesArr?.optString(ch)?.takeIf { it.isNotBlank() } ?: "Relay ${ch + 1}"
          }
          val pulses = List(8) { ch ->
            (pulseArr?.optInt(ch, 3) ?: 3).coerceIn(1, 3600)
          }
          add(
            SavedDevice(
              id = obj.getString("id"),
              name = obj.optString("name", obj.getString("id")),
              lastIp = obj.optString("lastIp", ""),
              sensorName = obj.optString("sensorName", "Sensor GPIO 19").ifBlank { "Sensor GPIO 19" },
              channelNames = names,
              defaultPulseSec = pulses,
            )
          )
        }
      }
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun saveToDisk(list: List<SavedDevice>) {
    val arr = JSONArray()
    for (dev in list) {
      val obj = JSONObject().apply {
        put("id", dev.id)
        put("name", dev.name)
        put("lastIp", dev.lastIp)
        put("sensorName", dev.sensorName)
        put("channelNames", JSONArray(dev.channelNames))
        put("defaultPulseSec", JSONArray(dev.defaultPulseSec))
      }
      arr.put(obj)
    }
    prefs.edit().putString("devices_json", arr.toString()).apply()
    _devices.value = list
  }
}
