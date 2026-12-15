package miso.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure offline QR matrix renderer (no external web services).
 */
@Composable
fun QrCodeMatrix(
    content: String,
    size: Dp = 220.dp,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    val matrix = remember(content) {
        runCatching {
            QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0)
        }.getOrNull()
    }
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(0.75.dp, colors.border)
    ) {
        Box(
            modifier = Modifier.padding(14.dp),
            contentAlignment = Alignment.Center
        ) {
            if (matrix != null) {
                Canvas(modifier = Modifier.size(size - 28.dp)) {
                    val cellW = this.size.width / matrix.width
                    val cellH = this.size.height / matrix.height
                    for (y in 0 until matrix.height) {
                        for (x in 0 until matrix.width) {
                            if (matrix.get(x, y)) {
                                drawRect(
                                    color = Color(0xFF141516),
                                    topLeft = Offset(x * cellW, y * cellH),
                                    size = Size(cellW + 0.5f, cellH + 0.5f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowInviteSheet(
    nickname: String,
    inviteCode: String,
    fingerprint: String,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.miso
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Your MISO invitation",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary
            )
            if (nickname.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = nickname,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            QrCodeMatrix(content = inviteCode, size = 224.dp)

            Spacer(modifier = Modifier.height(18.dp))

            Surface(
                color = colors.surfaceSecondary,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(0.75.dp, colors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "IDENTITY FINGERPRINT",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = formatGroupedDigits(fingerprint),
                        style = MonoStyle,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Scan in person to add and verify your public keys directly. Private keys never leave your phone.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = {
                    clipboard.setText(AnnotatedString(inviteCode))
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    copied = true
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (copied) "Invitation link copied" else "Copy invitation link")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddInviteSheet(
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit,
    onAcceptInvite: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.miso
    var manualCode by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Add trusted contact",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary
            )

            if (scanning && hasCameraPermission) {
                CameraQrScanner(
                    onCodeScanned = { code ->
                        scanning = false
                        onAcceptInvite(code)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp))
                )
                OutlinedButton(
                    onClick = { scanning = false },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.75.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Paste invitation link instead", color = colors.textPrimary)
                }
            } else {
                Text(
                    text = "Scan a contact's QR code in person or paste their MISO invitation link.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                OutlinedButton(
                    onClick = {
                        if (hasCameraPermission) {
                            scanning = true
                        } else {
                            onRequestCameraPermission()
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.75.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.QrCodeScanner,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (hasCameraPermission) "Scan QR code" else "Allow camera to scan QR",
                        color = colors.textPrimary
                    )
                }

                OutlinedTextField(
                    value = manualCode,
                    onValueChange = { manualCode = it },
                    label = { Text("Invitation link (miso:1:...)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.border,
                        focusedLabelColor = colors.accent,
                        cursorColor = colors.accent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.75.dp, colors.border),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("Cancel", color = colors.textSecondary)
                    }
                    Button(
                        onClick = {
                            onAcceptInvite(manualCode.trim())
                            onDismiss()
                        },
                        enabled = manualCode.trim().startsWith("miso:1:"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("Add contact")
                    }
                }
            }
        }
    }
}

/**
 * Minimal offline QR scanner built directly on Android Camera2 + ZXing core.
 * No Google Play Services, ML Kit, or external SDKs.
 */
@SuppressLint("MissingPermission")
@Composable
private fun CameraQrScanner(
    onCodeScanned: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val delivered = remember { AtomicBoolean(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val bgThread = remember { HandlerThread("miso-qr-cam").apply { start() } }
    val bgHandler = remember(bgThread) { Handler(bgThread.looper) }
    var cameraDevice by remember { mutableStateOf<CameraDevice?>(null) }
    var captureSession by remember { mutableStateOf<CameraCaptureSession?>(null) }
    var imageReader by remember { mutableStateOf<ImageReader?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { captureSession?.close() }
            runCatching { cameraDevice?.close() }
            runCatching { imageReader?.close() }
            bgThread.quitSafely()
        }
    }

    if (errorText != null) {
        Box(
            modifier = modifier.background(MaterialTheme.miso.surfaceSecondary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                errorText ?: "Camera unavailable",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.miso.destructive,
                modifier = Modifier.padding(16.dp)
            )
        }
        return
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                        openBackCamera(
                            context = context,
                            texture = surface,
                            bgHandler = bgHandler,
                            onOpened = { dev, sess, reader ->
                                cameraDevice = dev
                                captureSession = sess
                                imageReader = reader
                            },
                            onDecoded = { code ->
                                if (code.startsWith("miso:1:") && delivered.compareAndSet(false, true)) {
                                    post { onCodeScanned(code) }
                                }
                            },
                            onError = { msg -> post { errorText = msg } }
                        )
                    }

                    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean = true
                    override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit
                }
            }
        }
    )
}

@SuppressLint("MissingPermission")
private fun openBackCamera(
    context: Context,
    texture: SurfaceTexture,
    bgHandler: Handler,
    onOpened: (CameraDevice, CameraCaptureSession, ImageReader) -> Unit,
    onDecoded: (String) -> Unit,
    onError: (String) -> Unit
) {
    val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val cameraId = mgr.cameraIdList.firstOrNull { id ->
        mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
            CameraCharacteristics.LENS_FACING_BACK
    } ?: mgr.cameraIdList.firstOrNull()

    if (cameraId == null) {
        onError("No camera available on this device.")
        return
    }

    val qrReader = QRCodeReader()
    val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2)
    reader.setOnImageAvailableListener({ ir ->
        val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
        try {
            val plane = img.planes[0]
            val buf = plane.buffer
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            val source = PlanarYUVLuminanceSource(
                bytes,
                plane.rowStride,
                img.height,
                0,
                0,
                img.width,
                img.height,
                false
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            runCatching { qrReader.decode(bitmap, hints) }.getOrNull()?.text?.let(onDecoded)
        } finally {
            img.close()
        }
    }, bgHandler)

    texture.setDefaultBufferSize(640, 480)
    val previewSurface = Surface(texture)

    runCatching {
        mgr.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(previewSurface)
                    addTarget(reader.surface)
                }
                @Suppress("DEPRECATION")
                camera.createCaptureSession(
                    listOf(previewSurface, reader.surface),
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            runCatching {
                                session.setRepeatingRequest(request.build(), null, bgHandler)
                                onOpened(camera, session, reader)
                            }.onFailure { onError("Camera preview failed.") }
                        }

                        override fun onConfigureFailed(session: CameraCaptureSession) {
                            onError("Could not configure camera.")
                        }
                    },
                    bgHandler
                )
            }

            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
            }

            override fun onError(camera: CameraDevice, error: Int) {
                camera.close()
                onError("Camera error ($error).")
            }
        }, bgHandler)
    }.onFailure {
        reader.close()
        onError("Unable to open camera.")
    }
}
