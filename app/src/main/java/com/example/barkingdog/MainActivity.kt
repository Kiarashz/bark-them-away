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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.barkingdog.ui.theme.BarkingDogTheme
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetector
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
    val robotStatus by bleManager.connectionStatus.collectAsState()

    var showPrompt by remember { mutableStateOf(true) }
    var useRobot by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.addObserver(audioController)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(audioController)
            audioController.stopAudio()
            bleManager.closeConnection()
        }
    }

    // Determine required permissions based on choice
    val permissions = remember(useRobot) {
        val list = mutableListOf(Manifest.permission.CAMERA)
        if (useRobot) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                list.add(Manifest.permission.BLUETOOTH_SCAN)
                list.add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                list.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
        list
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

    LaunchedEffect(useRobot, hasRequiredPermissions, showPrompt) {
        if (!showPrompt) {
            val allGranted = permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
            hasRequiredPermissions = allGranted
            if (!allGranted) {
                permissionLauncher.launch(permissions.toTypedArray())
            } else if (useRobot) {
                bleManager.startScanning()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (hasRequiredPermissions && !showPrompt) {
            CameraPreview(
                audioController = audioController,
                bleManager = bleManager,
                useRobot = useRobot,
                robotStatus = robotStatus
            )
        } else if (!showPrompt) {
            PermissionDeniedScreen {
                permissionLauncher.launch(permissions.toTypedArray())
            }
        }

        if (showPrompt) {
            AlertDialog(
                onDismissRequest = { /* Require explicit selection */ },
                title = {
                    Text(
                        text = "Apitor Robot J Setup",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )
                },
                text = {
                    Column {
                        Text(
                            text = "Would you like to connect to Apitor Robot J?",
                            fontSize = 16.sp
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            )
                        ) {
                            Text(
                                text = "⚠️ Please make sure your Robot J is turned ON before connecting.",
                                modifier = Modifier.padding(12.dp),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            useRobot = true
                            showPrompt = false
                        }
                    ) {
                        Text("Connect to Robot J")
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = {
                            useRobot = false
                            showPrompt = false
                        }
                    ) {
                        Text("Ignore using Robot J")
                    }
                }
            )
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
        Text("Camera and required permissions are needed.")
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onRequestPermission) {
            Text("Grant Permissions")
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
fun CameraPreview(
    audioController: AudioController,
    bleManager: ApitorBleManager,
    useRobot: Boolean,
    robotStatus: RobotConnectionStatus
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }

    val fsmViewModel = remember(bleManager) { RobotFsmViewModel(bleManager) }
    val fsmUiState by fsmViewModel.uiState.collectAsState()

    var isBarking by remember { mutableStateOf(false) }

    LaunchedEffect(useRobot) {
        fsmViewModel.setRobotEnabled(useRobot)
    }

    LaunchedEffect(isBarking) {
        if (isBarking) {
            audioController.playSong2()
            if (!useRobot) {
                delay(60_000L)
            }
            isBarking = false
        } else {
            audioController.playSong1()
        }
    }

    DisposableEffect(Unit) {
        audioController.playSong1()
        onDispose {}
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                val executor = ContextCompat.getMainExecutor(ctx)
                val objectDetector = SpatialAnalyzer.createObjectDetector()
                val imageLabeler = SpatialAnalyzer.createImageLabeler()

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
                                            val labelPairs = labels.map { it.text to it.confidence }
                                            objectDetector.process(image)
                                                .addOnSuccessListener { objects ->
                                                    val cat = SpatialAnalyzer.processImageLabelsAndObjects(
                                                        labels = labelPairs,
                                                        detectedObjects = objects,
                                                        frameWidth = imageProxy.width,
                                                        frameHeight = imageProxy.height,
                                                        confidenceThreshold = 0.70f
                                                    )
                                                    fsmViewModel.onCatDetected(cat)
                                                    if (cat != null && !isBarking) {
                                                        isBarking = true
                                                    }
                                                }
                                                .addOnFailureListener {
                                                    val cat = SpatialAnalyzer.processImageLabelsAndObjects(
                                                        labels = labelPairs,
                                                        detectedObjects = emptyList(),
                                                        frameWidth = imageProxy.width,
                                                        frameHeight = imageProxy.height,
                                                        confidenceThreshold = 0.70f
                                                    )
                                                    fsmViewModel.onCatDetected(cat)
                                                }
                                                .addOnCompleteListener {
                                                    imageProxy.close()
                                                }
                                        }
                                        .addOnFailureListener {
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
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }, executor)

                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // Bounding Box Overlay for Target Lock
        CameraOverlay(detectedCat = fsmUiState.detectedCat)

        // Robot Dashboard & Telemetry Banner overlay if Robot mode is enabled
        if (useRobot) {
            RobotDashboardOverlay(
                uiState = fsmUiState,
                onEmergencyStopClick = { fsmViewModel.triggerEmergencyStop() },
                onResetErrorClick = { fsmViewModel.resetErrorState() }
            )
        }
    }
}
