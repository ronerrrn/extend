package io.extend.android.feature.qr

import android.util.Size
import android.view.ViewGroup
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.extend.android.core.protocol.PairingQrPayload
import java.util.concurrent.Executors

@Composable
fun QrScannerScreen(
    hasCameraPermission: Boolean,
    onRequestPermission: () -> Unit,
    onPayloadDetected: (PairingQrPayload) -> Unit,
    onSwitchToManual: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF080808)),
    ) {
        if (!hasCameraPermission) {
            CameraPermissionFallback(
                onRequestPermission = onRequestPermission,
                onSwitchToManual = onSwitchToManual,
                onClose = onClose,
            )
        } else {
            LiveCameraQrView(
                onPayloadDetected = onPayloadDetected,
                onSwitchToManual = onSwitchToManual,
                onClose = onClose,
            )
        }
    }
}

@Composable
private fun LiveCameraQrView(
    onPayloadDetected: (PairingQrPayload) -> Unit,
    onSwitchToManual: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var hasFlash by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    val previewView = remember(context) {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var boundProvider: ProcessCameraProvider? = null
        val analyzer = QrCodeAnalyzer(
            onValidPayload = { payload ->
                mainExecutor.execute { onPayloadDetected(payload) }
            },
            onInvalidQr = { message ->
                mainExecutor.execute { feedbackMessage = message }
            },
        )

        providerFuture.addListener(
            {
                runCatching {
                    val provider = providerFuture.get()
                    boundProvider = provider

                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build()

                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(analysisExecutor, analyzer) }

                    provider.unbindAll()
                    val bound = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                    camera = bound
                    hasFlash = bound.cameraInfo.hasFlashUnit()
                    cameraError = null
                }.onFailure {
                    cameraError = "Не удалось запустить камеру. Используйте ручное подключение."
                }
            },
            mainExecutor,
        )

        onDispose {
            runCatching { camera?.cameraControl?.enableTorch(false) }
            runCatching { boundProvider?.unbindAll() }
            camera = null
            analysisExecutor.shutdown()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize(),
        )

        ViewfinderMaskOverlay(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onClose,
                    color = Color(0xCC121212),
                    contentColor = Color(0xFFFAFAFA),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                ) {
                    Text(
                        text = "Назад",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }

                Text(
                    text = "QR-код Extend",
                    color = Color(0xFFFAFAFA),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp,
                )

                if (hasFlash) {
                    Surface(
                        onClick = {
                            val next = !torchEnabled
                            torchEnabled = next
                            camera?.cameraControl?.enableTorch(next)
                        },
                        color = if (torchEnabled) Color(0xFFFAFAFA) else Color(0xCC121212),
                        contentColor = if (torchEnabled) Color(0xFF0A0A0A) else Color(0xFFFAFAFA),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    ) {
                        Text(
                            text = if (torchEnabled) "Свет вкл" else "Фонарик",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(64.dp, 1.dp))
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val activeMessage = cameraError ?: feedbackMessage
                AnimatedVisibility(
                    visible = activeMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Surface(
                        color = Color(0xEEFAFAFA),
                        contentColor = Color(0xFF0D0D0D),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = activeMessage.orEmpty(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }

                Surface(
                    color = Color(0xCC121212),
                    contentColor = Color(0xFFE0E0E0),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0x28FFFFFF)),
                ) {
                    Text(
                        text = "Наведите камеру на QR-код в окне Extend на компьютере",
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                    )
                }

                OutlinedButton(
                    onClick = onSwitchToManual,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0x55FFFFFF)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xB3121212),
                        contentColor = Color(0xFFFAFAFA),
                    ),
                ) {
                    Text(
                        text = "Ввести IP и код вручную",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewfinderMaskOverlay(modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
    ) {
        val scrimColor = Color(0x99000000)
        drawRect(color = scrimColor)

        val frameSize = minOf(size.width, size.height) * 0.66f
        val left = (size.width - frameSize) / 2f
        val top = (size.height - frameSize) / 2f
        val cornerRadius = 14.dp.toPx()

        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = ComposeSize(frameSize, frameSize),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            blendMode = BlendMode.Clear,
        )

        val strokeWidth = 2.5.dp.toPx()
        val arm = 26.dp.toPx()
        val rect = Rect(left, top, left + frameSize, top + frameSize)
        val reticleColor = Color(0xFFFAFAFA)

        // Subtle outer hairline
        drawRoundRect(
            color = Color(0x3DFFFFFF),
            topLeft = Offset(rect.left, rect.top),
            size = ComposeSize(frameSize, frameSize),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            style = Stroke(width = 1.dp.toPx()),
        )

        // Four crisp corner markers
        val corners = listOf(
            // Top-left
            Triple(Offset(rect.left, rect.top + arm), Offset(rect.left, rect.top), Offset(rect.left + arm, rect.top)),
            // Top-right
            Triple(Offset(rect.right - arm, rect.top), Offset(rect.right, rect.top), Offset(rect.right, rect.top + arm)),
            // Bottom-left
            Triple(Offset(rect.left, rect.bottom - arm), Offset(rect.left, rect.bottom), Offset(rect.left + arm, rect.bottom)),
            // Bottom-right
            Triple(Offset(rect.right - arm, rect.bottom), Offset(rect.right, rect.bottom), Offset(rect.right, rect.bottom - arm)),
        )
        for ((p1, corner, p2) in corners) {
            drawLine(reticleColor, p1, corner, strokeWidth = strokeWidth, cap = StrokeCap.Square)
            drawLine(reticleColor, corner, p2, strokeWidth = strokeWidth, cap = StrokeCap.Square)
        }
    }
}

@Composable
private fun CameraPermissionFallback(
    onRequestPermission: () -> Unit,
    onSwitchToManual: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Доступ к камере",
            color = Color(0xFFFAFAFA),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.4).sp,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Камера нужна только для сканирования QR-кода Extend на экране компьютера. Изображение обрабатывается локально на устройстве.",
            color = Color(0xFFA8A8A8),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onRequestPermission,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFFAFAFA),
                contentColor = Color(0xFF0A0A0A),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text("Разрешить камеру", fontWeight = FontWeight.SemiBold)
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onSwitchToManual,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, Color(0xFF3A3A3A)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFAFAFA)),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text("Подключиться вручную", fontWeight = FontWeight.Medium)
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onClose,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, Color(0xFF282828)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFA8A8A8)),
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
        ) {
            Text("Назад")
        }
    }
}
