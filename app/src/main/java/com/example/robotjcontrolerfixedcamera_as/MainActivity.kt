package com.example.robotjcontrolerfixedcamera_as

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.example.robotjcontrolerfixedcamera_as.audio.AndroidRepellentSoundPlayer
import com.example.robotjcontrolerfixedcamera_as.ble.AndroidBleGattDriver
import com.example.robotjcontrolerfixedcamera_as.homography.ArUcoFloorCalibrator
import com.example.robotjcontrolerfixedcamera_as.homography.CalibrationRepository
import com.example.robotjcontrolerfixedcamera_as.homography.OpenCvMarkerPoseEstimator
import com.example.robotjcontrolerfixedcamera_as.homography.SharedPreferencesCalibrationStorage
import com.example.robotjcontrolerfixedcamera_as.thermal.ThermalAdaptationManager
import com.example.robotjcontrolerfixedcamera_as.ui.ControllerScreen
import com.example.robotjcontrolerfixedcamera_as.ui.ControllerViewModel

class MainActivity : ComponentActivity() {

    private lateinit var bleDriver: AndroidBleGattDriver
    private lateinit var repellentSoundPlayer: AndroidRepellentSoundPlayer
    private lateinit var thermalAdaptationManager: ThermalAdaptationManager
    private lateinit var controllerViewModel: ControllerViewModel
    private var hasCameraPermission by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val cameraGranted = grants[Manifest.permission.CAMERA]
            ?: (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED)
        hasCameraPermission = cameraGranted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        requestRequiredPermissions()

        bleDriver = AndroidBleGattDriver(applicationContext)
        repellentSoundPlayer = AndroidRepellentSoundPlayer(applicationContext)
        val calibrationRepository = CalibrationRepository(
            storage = SharedPreferencesCalibrationStorage(applicationContext)
        )
        thermalAdaptationManager = ThermalAdaptationManager(
            onThermalStatusChangedCallback = { status ->
                if (::controllerViewModel.isInitialized) {
                    controllerViewModel.onThermalStatusChanged(status)
                }
            }
        )
        controllerViewModel = ControllerViewModel(
            bleDriver = bleDriver,
            calibrationRepository = calibrationRepository,
            thermalAdaptationManager = thermalAdaptationManager,
            repellentSoundPlayer = repellentSoundPlayer,
            arUcoFloorCalibrator = ArUcoFloorCalibrator(OpenCvMarkerPoseEstimator())
        )

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                ControllerScreen(
                    viewModel = controllerViewModel,
                    hasCameraPermission = hasCameraPermission
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::thermalAdaptationManager.isInitialized) {
            thermalAdaptationManager.onForegroundResume(this)
        }
    }

    override fun onPause() {
        if (::controllerViewModel.isInitialized) {
            controllerViewModel.onActivityPaused()
        }
        if (::thermalAdaptationManager.isInitialized) {
            thermalAdaptationManager.onBackgroundPause(this)
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::thermalAdaptationManager.isInitialized) {
            thermalAdaptationManager.onBackgroundPause(this)
        }
        if (::bleDriver.isInitialized) {
            bleDriver.disconnect()
        }
        if (::repellentSoundPlayer.isInitialized) {
            repellentSoundPlayer.release()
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
