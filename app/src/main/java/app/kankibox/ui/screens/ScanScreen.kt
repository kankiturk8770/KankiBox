package app.kankibox.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.kankibox.R
import app.kankibox.ui.components.PageScaffold
import app.kankibox.util.AppLog
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Scans a server or subscription QR with the camera; the first code read is returned once. */
@Composable
fun ScanScreen(onResult: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    var failed by remember { mutableStateOf(false) }
    PageScaffold(stringResource(R.string.import_qr), onClose) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!granted || failed) {
                Column(Modifier.padding(24.dp)) {
                    Text(stringResource(if (failed) R.string.camera_failed else R.string.camera_needed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!failed) TextButton({ ask.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.allow)) }
                }
                return@Column
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CameraPreview(onResult) { failed = true }
                Box(Modifier.size(240.dp).border(2.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(24.dp)))
            }
        }
    }
}

@Composable
private fun CameraPreview(onResult: (String) -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val done = remember { AtomicBoolean(false) }
    val preview = remember { PreviewView(context) }
    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = try {
                future.get()
            } catch (error: ExecutionException) {
                AppLog.e("scan: the camera cannot be opened", error)
                onFailed()
                return@addListener
            }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)) }
            analysis.setAnalyzer(executor) { image ->
                image.use { frame ->
                    val text = decode(reader, frame) ?: return@use
                    if (done.compareAndSet(false, true)) ContextCompat.getMainExecutor(context).execute { onResult(text) }
                }
            }
            val view = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            provider.unbindAll()
            try {
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, view, analysis)
            } catch (error: IllegalArgumentException) {
                // No back camera, or none CameraX can use.
                AppLog.e("scan: no usable camera", error)
                onFailed()
            } catch (error: IllegalStateException) {
                AppLog.e("scan: the camera is in use or closed", error)
                onFailed()
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            if (future.isDone && !future.isCancelled) {
                try {
                    future.get().unbindAll()
                } catch (error: ExecutionException) {
                    AppLog.w("scan: the camera was never opened", error)
                }
            }
            executor.shutdown()
        }
    }
    AndroidView({ preview }, Modifier.fillMaxSize())
}

/** Reads the luminance plane of one frame; null when no QR code is in it. */
private fun decode(reader: MultiFormatReader, image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining()).also(buffer::get)
    val source = PlanarYUVLuminanceSource(data, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
    return try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (error: NotFoundException) {
        null
    } finally {
        reader.reset()
    }
}
