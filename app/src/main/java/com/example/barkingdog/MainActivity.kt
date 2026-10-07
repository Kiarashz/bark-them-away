package com.example.barkingdog

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.barkingdog.ui.theme.BarkingDogTheme
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            BarkingDogTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding)) {
                        CameraScreen()
                    }
                }
            }
        }
    }
}

class AudioController(private val context: Context) : DefaultLifecycleObserver {
    private var mediaPlayer: MediaPlayer? = null
    private var currentSong: Int = 0
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun playSong1() {
        if (currentSong == 1) return
        currentSong = 1
        play(R.raw.song1, loop = true)
    }

    fun playSong2() {
        if (currentSong == 2) return
        currentSong = 2
        
        // Maximize the media volume
        try {
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVolume, 0)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        play(R.raw.song2, loop = true)
    }

    private fun play(resId: Int, loop: Boolean) {
        stopAudio()
        try {
            mediaPlayer = MediaPlayer.create(context, resId)?.apply {
                isLooping = loop
                start()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun stopAudio() {
        try {
            mediaPlayer?.stop()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try {
            mediaPlayer?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaPlayer = null
    }

    override fun onPause(owner: LifecycleOwner) {
        mediaPlayer?.pause()
    }

    override fun onResume(owner: LifecycleOwner) {
        mediaPlayer?.start()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        stopAudio()
    }
}

@Composable
fun CameraScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val audioController = remember { AudioController(context) }
    val bleManager = remember { ApitorBleManager(context) }

    DisposableEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.addObserver(audioController)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(audioController)
            audioController.stopAudio()
            bleManager.closeConnection()
        }
    }

    val permissions = mutableListOf(Manifest.permission.CAMERA)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        permissions.add(Manifest.permission.BLUETOOTH_SCAN)
        permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    var hasRequiredPermissions by remember {
        mutableStateOf(permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED })
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { grantedMap ->
            hasRequiredPermissions = grantedMap.values.all { it }
        }
    )

    LaunchedEffect(hasRequiredPermissions) {
        if (!hasRequiredPermissions) {
            permissionLauncher.launch(permissions.toTypedArray())
        } else {
            bleManager.startScanning()
        }
    }

    if (hasRequiredPermissions) {
        CameraPreview(audioController = audioController, bleManager = bleManager)
    } else {
        PermissionDeniedScreen {
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }
}

@Composable
fun PermissionDeniedScreen(onRequestPermission: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Camera and Bluetooth permissions are required.")
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onRequestPermission) {
            Text("Grant Permissions")
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
fun CameraPreview(audioController: AudioController, bleManager: ApitorBleManager) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }

    var isBarking by remember { mutableStateOf(false) }

    LaunchedEffect(isBarking) {
        if (isBarking) {
            audioController.playSong2()
            bleManager.moveForwardAndLightRed()
            delay(2000L)
            bleManager.moveBackwardAndLightGreen()
            delay(2000L)
            bleManager.stopMovementAndLights()
            delay(56_000L) // Keep playing barking sound for the rest of the 1 minute
            isBarking = false
        } else {
            audioController.playSong1()
        }
    }

    DisposableEffect(Unit) {
        // Initially play song 1
        audioController.playSong1()
        onDispose {
            // Controller is stopped by lifecycle observer, but we can safely do it here too if needed
        }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val executor = ContextCompat.getMainExecutor(ctx)
            val imageLabeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)

            cameraProviderFuture.addListener({
                val cameraProvider = cameraProviderFuture.get()

                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }

                val imageAnalyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { analysis ->
                        analysis.setAnalyzer(executor) { imageProxy ->
                            val mediaImage = imageProxy.image
                            if (mediaImage != null) {
                                val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                                imageLabeler.process(image)
                                    .addOnSuccessListener { labels ->
                                        val hasCat = labels.any { it.text.equals("Cat", ignoreCase = true) && it.confidence >= 0.70f }
                                        if (hasCat && !isBarking) {
                                            isBarking = true
                                        }
                                    }
                                    .addOnCompleteListener {
                                        imageProxy.close()
                                    }
                            } else {
                                imageProxy.close()
                            }
                        }
                    }

                val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

                try {
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        preview,
                        imageAnalyzer
                    )
                } catch(e: Exception) {
                    e.printStackTrace()
                }
            }, executor)

            previewView
        },
        modifier = Modifier.fillMaxSize()
    )
}
