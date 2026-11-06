package com.example.robotjcontrolerfixedcamera_as

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import com.example.robotjcontrolerfixedcamera_as.ble.AndroidBleGattDriver
import com.example.robotjcontrolerfixedcamera_as.ui.ControllerScreen
import com.example.robotjcontrolerfixedcamera_as.ui.ControllerViewModel

class MainActivity : ComponentActivity() {

    private lateinit var bleDriver: AndroidBleGattDriver
    private lateinit var controllerViewModel: ControllerViewModel

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Permissions handled reactively by BLE & Camera subsystems
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestRequiredPermissions()

        bleDriver = AndroidBleGattDriver(applicationContext)
        controllerViewModel = ControllerViewModel(bleDriver = bleDriver)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                ControllerScreen(viewModel = controllerViewModel)
            }
        }
    }

    override fun onDestroy() {
        if (::bleDriver.isInitialized) {
            bleDriver.disconnect()
        }
        super.onDestroy()
    }

    private fun requestRequiredPermissions() {
        val permissions = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }.toTypedArray()

        permissionLauncher.launch(permissions)
    }
}
