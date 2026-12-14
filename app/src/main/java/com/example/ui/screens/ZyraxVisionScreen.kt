package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.JarvisUiState
import com.example.ui.components.HudGlassCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.WarningAmber

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZyraxVisionScreen(
    uiState: JarvisUiState,
    onAnalyzeCapture: (Bitmap, String) -> Unit,
    onAnalyzeImageUri: (Uri, String) -> Unit,
    onToggleTorch: () -> Unit,
    onRefreshTelemetry: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val jc = LocalJarvisColors.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var useFrontCamera by remember { mutableStateOf(false) }
    var visionPrompt by remember { mutableStateOf("Identify what you see, read any visible text, and explain concisely.") }
    var capturedPreview by remember { mutableStateOf<Bitmap?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var selectedPresetIdx by remember { mutableIntStateOf(0) }

    val presets = remember {
        listOf(
            "Identify" to "Identify what is in front of me and highlight the key details.",
            "Read & Translate" to "Read all visible text accurately and translate to English if in another language.",
            "Solve / Math" to "Solve any equation, chart, or problem visible with clear step-by-step math.",
            "Tech / Code" to "Inspect this circuit, error, or UI screen and suggest the exact next action."
        )
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    capturedPreview = BitmapFactory.decodeStream(stream)
                }
            }
            onAnalyzeImageUri(uri, visionPrompt)
        }
    }

    LaunchedEffect(Unit) {
        onRefreshTelemetry()
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }
    val previewView = remember { PreviewView(context) }

    DisposableEffect(hasCameraPermission, useFrontCamera, lifecycleOwner) {
        var boundProvider: ProcessCameraProvider? = null
        if (hasCameraPermission) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                runCatching {
                    val provider = future.get()
                    boundProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val selector = if (useFrontCamera) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
                    cameraError = null
                }.onFailure { ex ->
                    cameraError = ex.message ?: "Camera unavailable on this device"
                }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose {
            runCatching { boundProvider?.unbindAll() }
        }
    }

    val captureAndAnalyze = {
        val executor = ContextCompat.getMainExecutor(context)
        imageCapture.takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bmp = try {
                        val raw = image.toBitmap()
                        val rot = image.imageInfo.rotationDegrees.toFloat()
                        if (rot != 0f) {
                            val matrix = Matrix().apply { postRotate(rot) }
                            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                        } else {
                            raw
                        }
                    } finally {
                        image.close()
                    }
                    capturedPreview = bmp
                    onAnalyzeCapture(bmp, visionPrompt)
                }

                override fun onError(exception: ImageCaptureException) {
                    cameraError = exception.message ?: "Frame capture failed"
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live Viewfinder or Camera Permission Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(310.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF060E20))
                .border(1.2.dp, ArcCyan.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
        ) {
            if (hasCameraPermission) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )
                VisionArOverlayCanvas(modifier = Modifier.fillMaxSize())
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Visibility,
                        contentDescription = null,
                        tint = ArcCyan,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "ZYRAX Vision Eyes",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Grant Camera access to scan real-world objects, documents, charts, and equations with NVIDIA Vision AI — or pick a photo without permissions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = jc.mutedSlate
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        modifier = Modifier.testTag("grant_vision_camera_btn")
                    ) {
                        Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Enable Vision Camera")
                    }
                }
            }

            // Top HUD status + controls inside viewfinder
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val tel = uiState.hardwareTelemetry
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xAA040C1C))
                        .border(1.dp, ArcCyan.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Icon(Icons.Filled.Explore, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = buildString {
                            append(if (tel.compassDegrees != null) "${tel.compassDegrees}° ${tel.compassCardinal}" else "AR HUD")
                            tel.ambientLux?.let { append(" • ${it.toInt()} lx") }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(
                        onClick = {
                            galleryPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA040C1C))
                            .testTag("vision_pick_photo_btn")
                    ) {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = "Pick image to analyze", tint = ArcCyan)
                    }
                    if (hasCameraPermission) {
                        IconButton(
                            onClick = onToggleTorch,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xAA040C1C))
                                .testTag("vision_torch_btn")
                        ) {
                            Icon(
                                imageVector = if (uiState.torchEnabled) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                                contentDescription = "Toggle flashlight",
                                tint = if (uiState.torchEnabled) WarningAmber else Color.White
                            )
                        }
                        IconButton(
                            onClick = { useFrontCamera = !useFrontCamera },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xAA040C1C))
                                .testTag("vision_flip_camera_btn")
                        ) {
                            Icon(Icons.Filled.Cameraswitch, contentDescription = "Switch front/back camera", tint = Color.White)
                        }
                    }
                }
            }
        }

        cameraError?.let { err ->
            Text(
                text = "Camera note: $err (You can still analyze any photo via the Gallery button above.)",
                style = MaterialTheme.typography.bodySmall,
                color = WarningAmber
            )
        }

        // Preset Mode Chips & Prompt Input
        HudGlassCard(contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("MULTIMODAL VISION TARGET", style = MaterialTheme.typography.labelLarge, color = ArcCyan)
                StatusBadge(
                    text = if (uiState.isOnline) "NEMOTRON VL 120B" else "OFFLINE",
                    color = if (uiState.isOnline) ProfitEmerald else WarningAmber
                )
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                presets.forEachIndexed { idx, (label, promptText) ->
                    FilterChip(
                        selected = selectedPresetIdx == idx,
                        onClick = {
                            selectedPresetIdx = idx
                            visionPrompt = promptText
                        },
                        label = { Text(label) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = visionPrompt,
                onValueChange = { visionPrompt = it },
                label = { Text("Ask ZYRAX what to inspect") },
                maxLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vision_prompt_input")
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = captureAndAnalyze,
                    enabled = hasCameraPermission && !uiState.isAnalyzingVision,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vision_capture_btn")
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (uiState.isAnalyzingVision) "Scanning..." else "Scan & Analyze")
                }
                OutlinedButton(
                    onClick = {
                        galleryPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !uiState.isAnalyzingVision,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("vision_gallery_btn")
                ) {
                    Text("Photo")
                }
            }
        }

        // Captured Thumbnail + Analysis Output Card
        if (uiState.isAnalyzingVision || uiState.visionAnalysisResult != null || capturedPreview != null) {
            HudGlassCard(
                borderColor = SoftTurquoise.copy(alpha = 0.45f),
                contentPadding = PaddingValues(14.dp)
            ) {
                if (uiState.isAnalyzingVision) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ArcCyan)
                    Spacer(Modifier.height(8.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    capturedPreview?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Captured frame preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, ArcCyan.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ZYRAX VISUAL READOUT",
                            style = MaterialTheme.typography.labelMedium,
                            color = SoftTurquoise
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = uiState.visionAnalysisResult ?: "Frame captured — ready for analysis.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VisionArOverlayCanvas(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "ArScanLine")
    val scanY by transition.animateFloat(
        initialValue = 0.12f,
        targetValue = 0.88f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ScanLineY"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val padX = w * 0.14f
        val padY = h * 0.16f
        val bracket = 28.dp.toPx()
        val strokeW = 2.2.dp.toPx()

        // 4 AR corner brackets
        val corners = listOf(
            Offset(padX, padY) to (Offset(padX + bracket, padY) to Offset(padX, padY + bracket)),
            Offset(w - padX, padY) to (Offset(w - padX - bracket, padY) to Offset(w - padX, padY + bracket)),
            Offset(padX, h - padY) to (Offset(padX + bracket, h - padY) to Offset(padX, h - padY - bracket)),
            Offset(w - padX, h - padY) to (Offset(w - padX - bracket, h - padY) to Offset(w - padX, h - padY - bracket))
        )
        corners.forEach { (origin, arms) ->
            drawLine(ArcCyan, origin, arms.first, strokeWidth = strokeW)
            drawLine(ArcCyan, origin, arms.second, strokeWidth = strokeW)
        }

        // Center target circle
        drawCircle(
            color = ArcCyan.copy(alpha = 0.35f),
            radius = 22.dp.toPx(),
            center = Offset(w / 2f, h / 2f),
            style = Stroke(width = 1.4.dp.toPx())
        )

        // Animated laser scan line
        val lineY = h * scanY
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, ArcCyan.copy(alpha = 0.85f), Color.Transparent)
            ),
            start = Offset(padX, lineY),
            end = Offset(w - padX, lineY),
            strokeWidth = 2.dp.toPx()
        )
    }
}
