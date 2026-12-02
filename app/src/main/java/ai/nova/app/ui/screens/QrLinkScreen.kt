package ai.nova.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.core.auth.AuthException
import ai.nova.core.auth.DeviceLinkCodes
import ai.nova.core.qr.QrCodes
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Подключение компьютера к аккаунту телефона по QR: камера читает код с экрана,
 * телефон подтверждает его на сервере, и Windows входит в тот же аккаунт.
 * Пароль не вводится, токены телефона по сети не уходят.
 */
@Composable
fun QrLinkScreen(c: AppContainer, onClose: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var manualCode by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok }

    fun link(raw: String) {
        if (busy || done) return
        val parsed = DeviceLinkCodes.parseQr(raw)
        if (parsed == null) {
            message = "Это не код Нова. Откройте на компьютере «Настройки → Аккаунт» и отсканируйте код оттуда."
            return
        }
        busy = true
        message = null
        scope.launch {
            try {
                // Строка из QR целиком: кроме кода в ней секрет компьютера, им закрывается ключ шифрования.
                c.linkComputer(raw)
                done = true
                message = null
                onDone()
            } catch (e: AuthException) {
                message = e.message
            } catch (e: Exception) {
                message = "Не получилось связать: ${e.message ?: e::class.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { if (!granted) askCamera.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted && !manual) {
            CameraScanner(enabled = !busy && !done) { link(it) }
        }
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (done) "Компьютер подключён" else "Наведите камеру на QR",
                    color = Color.White, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Закрыть", tint = Color.White) }
            }
            Spacer(Modifier.height(10.dp))
            // Рамка подсказывает, куда целиться: код на экране компьютера небольшой.
            Box(
                Modifier.size(240.dp).background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(28.dp)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    busy -> CircularProgressIndicator(color = Color.White)
                    done -> Text("✓", color = Color.White, style = MaterialTheme.typography.displayMedium)
                    !granted -> Text(
                        "Без камеры код можно ввести вручную",
                        color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                    else -> Text("")
                }
            }
            Spacer(Modifier.weight(1f))
            message?.let {
                Text(it, color = Color(0xFFFFB4AB), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
            }
            if (done) {
                PrimaryButton("Готово", { onClose() }, modifier = Modifier.fillMaxWidth())
            } else {
                if (manual) {
                    NovaField(manualCode, { manualCode = it.uppercase().take(9) }, "Код с экрана компьютера", placeholder = "ABCD-EFGH")
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SecondaryButton("К камере", { manual = false; message = null }, modifier = Modifier.weight(1f))
                        PrimaryButton(
                            if (busy) "Подключаю…" else "Подключить",
                            { link(manualCode) },
                            enabled = !busy && DeviceLinkCodes.normalize(manualCode) != null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    SecondaryButton("Ввести код вручную", { manual = true; message = null }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "На компьютере: Нова → Настройки → Аккаунт. Код действует 5 минут.",
                        color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (!granted && !manual) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Разрешить камеру", { askCamera.launch(Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Поток с камеры: превью для наведения и каждый кадр — распознавателю QR. */
@Composable
private fun CameraScanner(enabled: Boolean, onCode: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    val active = rememberUpdatedState(enabled)
    val analyzer = remember { QrAnalyzer { text -> if (active.value) onCode(text) } }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                    val preview = Preview.Builder().build().also { it.surfaceProvider = surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(executor, analyzer) }
                    runCatching {
                        provider.unbindAll()
                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    }.onFailure { ai.nova.core.util.Logger.w("QrLink", "Камера не открылась", it) }
                }, ContextCompat.getMainExecutor(ctx))
            }
        },
    )
}

/** Разбор кадров в фоне; ошибки не должны ронять превью. */
private class QrAnalyzer(private val onDecoded: (String) -> Unit) : ImageAnalysis.Analyzer {

    override fun analyze(image: ImageProxy) {
        try {
            val bitmap = runCatching { image.toBitmap() }.getOrNull() ?: return
            val scaled = downscale(bitmap)
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            if (scaled !== bitmap) scaled.recycle()
            QrCodes.decode(pixels, scaled.width, scaled.height)?.let(onDecoded)
        } catch (e: Exception) {
            ai.nova.core.util.Logger.w("QrLink", "Кадр не разобран", e)
        } finally {
            image.close()
        }
    }

    /** Крупные кадры распознаются так же, но разбираются в разы дольше. */
    private fun downscale(src: Bitmap): Bitmap {
        val max = maxOf(src.width, src.height)
        if (max <= MAX_SIDE) return src
        val k = MAX_SIDE.toFloat() / max
        return Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), false)
            .also { src.recycle() }
    }

    private companion object { const val MAX_SIDE = 1080 }
}
