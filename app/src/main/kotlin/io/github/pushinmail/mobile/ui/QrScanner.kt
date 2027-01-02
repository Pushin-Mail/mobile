package io.github.pushinmail.mobile.ui

import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.servers.decodeQr
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.awaitCancellation

@Composable
fun QrScanner(modifier: Modifier, onCode: (String) -> Unit, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val preview = remember { PreviewView(context) }
    AndroidView(factory = { preview }, modifier = modifier.testTag("pairing_camera"))
    LaunchedEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null
        try {
            provider = ProcessCameraProvider.awaitInstance(context)
            val finder = Preview.Builder().build().apply { surfaceProvider = preview.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            val found = AtomicBoolean()
            analysis.setAnalyzer(executor) { image ->
                val text = image.use(::decodeImage)
                if (text != null && found.compareAndSet(false, true)) preview.post { onCode(text) }
            }
            val camera = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA)
                .firstOrNull(provider::hasCamera) ?: return@LaunchedEffect onUnavailable()
            provider.bindToLifecycle(lifecycleOwner, camera, finder, analysis)
            awaitCancellation()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(LOG_TAG, "The camera did not start: ${describeSafely(error)}")
            onUnavailable()
        } finally {
            provider?.unbindAll()
            executor.shutdown()
        }
    }
}

private fun decodeImage(image: ImageProxy): String? {
    val plane = image.planes.first()
    val bytes = ByteArray(plane.rowStride * image.height)
    val buffer = plane.buffer.apply { rewind() }
    buffer.get(bytes, 0, minOf(buffer.remaining(), bytes.size))
    return decodeQr(bytes, plane.rowStride, image.width, image.height)
}
