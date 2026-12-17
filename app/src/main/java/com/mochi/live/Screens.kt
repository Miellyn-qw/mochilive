package com.mochi.live

import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun toast(ctx: android.content.Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

object ThumbCache {
    val c = object : android.util.LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
}

@Composable
fun Thumb(uri: Uri, px: Int, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val ctx = LocalContext.current
    val key = "$uri#$px"
    val bmp by produceState<Bitmap?>(ThumbCache.c.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.loadThumbnail(uri, Size(px, px), null) }.getOrNull()
            }?.also { ThumbCache.c.put(key, it) }
        }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, modifier, contentScale = scale)
    else Box(modifier.background(Color(0xFF2A2F39)))
}

@Composable
fun BoxScope.Tag(t: String) {
    Text(
        t, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
            .background(Color(0xAA000000), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
fun Gallery(list: List<Media>, onOpen: (Media) -> Unit) {
    var f by remember { mutableIntStateOf(0) }
    val shown = when (f) {
        1 -> list.filter { it.live }
        2 -> list.filter { it.isVideo }
        3 -> list.filter { !it.isVideo && !it.live }
        else -> list
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("🍡 MochiLive", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp, 12.dp))
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Semua", "Live Photo", "Video", "Foto").forEachIndexed { i, t ->
                FilterChip(selected = f == i, onClick = { f = i }, label = { Text(t) })
            }
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Belum ada item") }
        } else {
            LazyVerticalGrid(
                GridCells.Fixed(3), Modifier.fillMaxSize().padding(top = 8.dp),
                contentPadding = PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                items(shown, key = { it.uri.toString() }) { m ->
                    Box(Modifier.aspectRatio(1f).clickable { onOpen(m) }) {
                        Thumb(m.uri, 320, Modifier.fillMaxSize())
                        if (m.live) Tag("● LIVE") else if (m.isVideo) Tag("▶")
                    }
                }
            }
        }
    }
}

@Composable
fun Viewer(m: Media, onClose: () -> Unit, onEdit: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mp4 by remember { mutableStateOf<File?>(null) }
    var playing by remember { mutableStateOf(false) }
    val exo = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { exo.release() } }

    LaunchedEffect(m.uri) {
        if (m.live) mp4 = withContext(Dispatchers.IO) {
            val f = File(ctx.cacheDir, "live_${System.currentTimeMillis()}.mp4")
            if (MotionPhoto.extract(ctx.contentResolver, m.uri, f)) f else null
        }
    }
    LaunchedEffect(mp4, m.isVideo) {
        if (m.isVideo) { exo.setMediaItem(MediaItem.fromUri(m.uri)); exo.prepare() }
        else mp4?.let { exo.setMediaItem(MediaItem.fromUri(Uri.fromFile(it))); exo.repeatMode = Player.REPEAT_MODE_OFF; exo.prepare() }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("✕ Tutup") }
            Text(m.name, color = Color.White, fontSize = 13.sp, maxLines = 1)
        }
        val gesture = if (m.live) Modifier.pointerInput(mp4) {
            detectTapGestures(onPress = {
                if (mp4 != null) {
                    playing = true; exo.seekTo(0); exo.play()
                    tryAwaitRelease()
                    exo.pause(); exo.seekTo(0); playing = false
                }
            })
        } else Modifier
        Box(Modifier.weight(1f).fillMaxWidth().then(gesture), contentAlignment = Alignment.Center) {
            if (m.isVideo) {
                AndroidView({ PlayerView(it).apply { player = exo } }, Modifier.fillMaxSize())
            } else {
                Thumb(m.uri, 1600, Modifier.fillMaxSize(), ContentScale.Fit)
                if (playing) AndroidView({
                    PlayerView(it).apply { useController = false; setShutterBackgroundColor(android.graphics.Color.TRANSPARENT); player = exo }
                }, Modifier.fillMaxSize())
            }
            if (m.live) Tag("● LIVE")
        }
        if (m.live) {
            Text("Tekan & tahan gambar untuk memutar", color = Color.LightGray, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row(Modifier.fillMaxWidth().padding(12.dp).navigationBarsPadding(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                    val f = mp4 ?: return@OutlinedButton
                    scope.launch {
                        val u = withContext(Dispatchers.IO) { Saver.saveVideo(ctx, f) }
                        toast(ctx, if (u != null) "Video disimpan di Movies/MochiLive" else "Gagal menyimpan")
                    }
                }) { Text("🎞️ Jadi Video") }
                OutlinedButton(modifier = Modifier.weight(1f), onClick = { mp4?.let { onEdit(Uri.fromFile(it)) } }) { Text("✏️ Edit") }
            }
        }
    }
}

@Composable
fun ConvertScreen(initial: Uri?, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var src by remember { mutableStateOf(initial) }
    var dur by remember { mutableLongStateOf(0L) }
    var start by remember { mutableFloatStateOf(0f) }
    var len by remember { mutableFloatStateOf(10f) }
    var frameT by remember { mutableFloatStateOf(0f) }
    var galCover by remember { mutableStateOf<Uri?>(null) }
    var useGal by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    val durS = dur / 1000f

    val pickV = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) src = u }
    val pickC = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) { galCover = u; useGal = true } }

    LaunchedEffect(src) {
        src?.let { u ->
            dur = withContext(Dispatchers.IO) { Tools.durationMs(ctx, u) }
            start = 0f; frameT = 0f; len = minOf(10f, dur / 1000f).coerceAtLeast(1f)
        }
    }
    val maxLen = maxOf(1.5f, minOf(60f, durS - start))
    val lenV = len.coerceIn(1f, maxLen)
    val fT = frameT.coerceIn(start, start + lenV)
    LaunchedEffect(src, fT, useGal, galCover) {
        preview = withContext(Dispatchers.IO) {
            if (useGal) galCover?.let { Tools.loadBitmap(ctx, it) } else src?.let { Tools.frameAt(ctx, it, (fT * 1000).toLong()) }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(if (initial != null) "Edit Live Photo" else "Video → Live Photo", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        if (initial == null) {
            Button(onClick = { pickV.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, modifier = Modifier.fillMaxWidth()) {
                Text(if (src == null) "📁 Pilih video dari galeri" else "📁 Ganti video")
            }
        }
        if (src != null && dur > 0) {
            Spacer(Modifier.height(12.dp))
            Text("Mulai dari: ${"%.1f".format(start)} s")
            Slider(value = start, onValueChange = { start = it }, valueRange = 0f..maxOf(durS - 1f, 0.5f))
            Text("Durasi Live Photo: ${"%.0f".format(lenV)} s (maks ${"%.0f".format(maxLen)} s)")
            Slider(value = lenV, onValueChange = { len = it }, valueRange = 1f..maxLen)

            Spacer(Modifier.height(8.dp))
            Text("Sampul", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !useGal, onClick = { useGal = false }, label = { Text("Frame video") })
                FilterChip(selected = useGal, onClick = { pickC.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, label = { Text("Dari galeri") })
            }
            if (!useGal) {
                Text("Frame di: ${"%.1f".format(fT)} s")
                Slider(value = fT, onValueChange = { frameT = it }, valueRange = start..(start + lenV))
            }
            preview?.let {
                Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 260.dp).padding(vertical = 8.dp), contentScale = ContentScale.Fit)
            }
            Button(
                enabled = !busy, modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val s = src ?: return@Button
                    val cover = preview ?: run { toast(ctx, "Sampul belum siap"); return@Button }
                    scope.launch {
                        busy = true
                        val sMs = (start * 1000).toLong()
                        val eMs = minOf(dur, sMs + (lenV * 1000).toLong())
                        val tmp = File(ctx.cacheDir, "trim.mp4")
                        val ok = Tools.trim(ctx, s, sMs, eMs, tmp)
                        if (ok) {
                            val pts = if (useGal) 0L else ((fT - start) * 1_000_000).toLong()
                            val out = withContext(Dispatchers.IO) { Saver.saveMotion(ctx, Tools.jpeg(cover), tmp, pts) }
                            toast(ctx, if (out != null) "Live Photo tersimpan di Pictures/MochiLive ✓" else "Gagal menyimpan")
                            busy = false
                            if (out != null) onDone()
                        } else { busy = false; toast(ctx, "Gagal memproses video") }
                    }
                }
            ) { Text(if (busy) "Memproses…" else if (initial != null) "Simpan sebagai Live Photo baru" else "Buat Live Photo") }
        }
        if (initial != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Batal") }
        }
    }
}
