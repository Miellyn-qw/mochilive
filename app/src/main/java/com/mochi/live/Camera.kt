package com.mochi.live

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

private val YELLOW = Color(0xFFFFD60A)

@Composable
fun CameraScreen(onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val need = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    var perm by remember { mutableStateOf(need.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) }
    val req = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> perm = r.values.all { it } }
    LaunchedEffect(Unit) { if (!perm) req.launch(need) }
    if (perm) CameraBody(onSaved)
    else Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Izinkan kamera & mikrofon untuk memakai kamera") }
}

@Composable
private fun CameraBody(onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val exec = remember { ContextCompat.getMainExecutor(ctx) }
    val pv = remember { PreviewView(ctx) }
    val holder = remember { arrayOfNulls<ProcessCameraProvider>(1) }

    var front by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("live") }      // foto | live | video
    var durS by remember { mutableIntStateOf(3) }         // total Live duration (seconds)
    var torch by remember { mutableStateOf(false) }
    var grid by remember { mutableStateOf(false) }
    var timer by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var count by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var recVideo by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<Recording?>(null) }
    var cam by remember { mutableStateOf<Camera?>(null) }
    var vc by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var ic by remember { mutableStateOf<ImageCapture?>(null) }

    DisposableEffect(Unit) { onDispose { runCatching { active?.stop() }; holder[0]?.unbindAll() } }

    LaunchedEffect(front, mode) {
        val p = suspendCancellableCoroutine<ProcessCameraProvider> { c ->
            val f = ProcessCameraProvider.getInstance(ctx)
            f.addListener({ c.resume(f.get()) }, exec)
        }
        holder[0] = p
        p.unbindAll()
        val prev = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
        val sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        runCatching {
            if (mode == "foto") {
                val i = ImageCapture.Builder().build()
                ic = i; vc = null
                cam = p.bindToLifecycle(owner, sel, prev, i)
            } else {
                val v = VideoCapture.withOutput(
                    Recorder.Builder().setQualitySelector(
                        QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
                    ).build()
                )
                vc = v; ic = null
                cam = p.bindToLifecycle(owner, sel, prev, v)
            }
        }.onFailure { toast(ctx, "Kamera gagal dibuka") }
        zoom = 1f; torch = false
    }
    LaunchedEffect(torch, cam) { cam?.cameraControl?.enableTorch(torch) }
    LaunchedEffect(zoom, cam) {
        cam?.let {
            val zs = it.cameraInfo.zoomState.value
            it.cameraControl.setZoomRatio(zoom.coerceIn(zs?.minZoomRatio ?: 1f, zs?.maxZoomRatio ?: 1f))
        }
    }

    fun startRec(f: File, onFinish: (Boolean) -> Unit): Recording? {
        val v = vc ?: return null
        return v.output.prepareRecording(ctx, FileOutputOptions.Builder(f).build())
            .withAudioEnabled()
            .start(exec) { ev -> if (ev is VideoRecordEvent.Finalize) onFinish(!ev.hasError()) }
    }

    fun shutter() {
        if (mode == "video" && active != null) { active?.stop(); active = null; recVideo = false; return }
        if (busy) return
        scope.launch {
            busy = true
            for (n in timer downTo 1) { count = "$n"; delay(1000) }
            count = ""
            val out = File(ctx.cacheDir, "rec.mp4")
            when (mode) {
                "foto" -> {
                    val i = ic
                    if (i == null) { busy = false } else {
                        val cv = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, "MOCHI_${System.currentTimeMillis()}.jpg")
                            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/MochiLive")
                        }
                        i.takePicture(
                            ImageCapture.OutputFileOptions.Builder(ctx.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv).build(),
                            exec,
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(o: ImageCapture.OutputFileResults) { busy = false; onSaved() }
                                override fun onError(e: ImageCaptureException) { busy = false }
                            })
                    }
                }
                "live" -> {
                    out.delete()
                    val r = startRec(out) { ok ->
                        scope.launch {
                            if (ok) {
                                withContext(Dispatchers.IO) {
                                    Tools.frameAt(ctx, Uri.fromFile(out), 300)?.let { Saver.saveMotion(ctx, Tools.jpeg(it), out, 300_000) }
                                }
                                onSaved(); toast(ctx, "Live Photo tersimpan ✓")
                            }
                            busy = false; count = ""
                        }
                    }
                    active = r
                    if (r == null) busy = false else {
                        for (s in durS downTo 1) { count = "● ${s}s"; delay(1000) }
                        r.stop(); active = null
                    }
                }
                else -> {
                    out.delete()
                    active = startRec(out) { ok ->
                        scope.launch {
                            if (ok) { withContext(Dispatchers.IO) { Saver.saveVideo(ctx, out) }; onSaved(); toast(ctx, "Video tersimpan ✓") }
                        }
                    }
                    recVideo = active != null; busy = false
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ pv }, Modifier.fillMaxSize())
        if (grid) Canvas(Modifier.fillMaxSize()) {
            for (i in 1..2) {
                val x = size.width * i / 3; val y = size.height * i / 3
                drawLine(Color(0x88FFFFFF), Offset(x, 0f), Offset(x, size.height), 2f)
                drawLine(Color(0x88FFFFFF), Offset(0f, y), Offset(size.width, y), 2f)
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ torch = !torch }) { Text("⚡", color = if (torch) YELLOW else Color.White, fontSize = 20.sp) }
            TextButton({ timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }) { Text("⏱ $timer", color = if (timer > 0) YELLOW else Color.White) }
            TextButton({ grid = !grid }) { Text("▦", color = if (grid) YELLOW else Color.White, fontSize = 20.sp) }
        }
        if (count.isNotEmpty()) Text(count, color = Color.White, fontSize = 72.sp, modifier = Modifier.align(Alignment.Center))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (mode == "live") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 10).forEach { d -> FilterChip(selected = durS == d, onClick = { durS = d }, label = { Text("${d}s") }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(1f, 2f).forEach { z -> TextButton({ zoom = z }) { Text("${z.toInt()}×", color = if (zoom == z) YELLOW else Color.White) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("foto" to "FOTO", "live" to "LIVE", "video" to "VIDEO").forEach { (k, t) ->
                    TextButton({ if (!busy && active == null) mode = k }) { Text(t, color = if (mode == k) YELLOW else Color.White, fontSize = 13.sp) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(48.dp))
                Box(Modifier.size(76.dp).border(4.dp, Color.White, CircleShape).padding(6.dp).clip(CircleShape)
                    .background(if (mode == "video") Color(0xFFFF3B30) else Color.White).clickable { shutter() }, Alignment.Center) {
                    if (recVideo || (busy && mode == "live")) Box(Modifier.size(24.dp).background(Color.Black.copy(alpha = .25f)))
                }
                TextButton({ if (!busy && active == null) front = !front }, Modifier.size(48.dp)) { Text("🔄", fontSize = 22.sp) }
            }
        }
    }
}
