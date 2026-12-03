package id.asad.relay8

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import id.asad.relay8.ui.control.RelayControlScreen
import id.asad.relay8.ui.devices.DeviceListScreen
import id.asad.relay8.ui.provision.AddDeviceScreen

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(DeviceListRoute)

  NavDisplay(
    backStack = backStack,
    onBack = {
      if (backStack.size > 1) {
        backStack.removeLastOrNull()
      }
    },
    entryProvider =
      entryProvider {
        entry<DeviceListRoute> {
          DeviceListScreen(
            onAddDeviceClick = { backStack.add(AddDeviceRoute) },
            onOpenDevice = { deviceId -> backStack.add(RelayControlRoute(deviceId)) },
          )
        }
        entry<AddDeviceRoute> {
          AddDeviceScreen(
            onBack = {
              if (backStack.size > 1) backStack.removeLastOrNull()
            },
            onDeviceAdded = { deviceId ->
              if (backStack.size > 1) backStack.removeLastOrNull()
              backStack.add(RelayControlRoute(deviceId))
            },
          )
        }
        entry<RelayControlRoute> { route ->
          RelayControlScreen(
            deviceId = route.deviceId,
            onBack = {
              if (backStack.size > 1) backStack.removeLastOrNull()
            },
          )
        }
      },
  )
}
