package com.mochi.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = Color(0xFF7C5CFF), background = Color(0xFF0F1115), surface = Color(0xFF1A1D24))
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App() }
            }
        }
    }
}

private fun storagePerms(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

private fun hasStorage(c: Context) = storagePerms().all { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }

@Composable
fun App() {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var list by remember { mutableStateOf<List<Media>>(emptyList()) }
    var open by remember { mutableStateOf<Media?>(null) }
    var edit by remember { mutableStateOf<Uri?>(null) }
    var ok by remember { mutableStateOf(hasStorage(ctx)) }
    val req = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ok = hasStorage(ctx) }

    LaunchedEffect(Unit) { if (!ok) req.launch(storagePerms()) }
    LaunchedEffect(ok, refresh) { if (ok) { val l = Repo.load(ctx.contentResolver); list = l; Repo.detect(ctx.contentResolver, l) { list = it } } }
    BackHandler(open != null || edit != null) { if (edit != null) edit = null else open = null }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    listOf("🖼️" to "Galeri", "🎞️" to "Konversi", "📷" to "Kamera").forEachIndexed { i, (e, l) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(e) }, label = { Text(l) })
                    }
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad)) {
                when (tab) {
                    0 -> Gallery(list) { open = it }
                    1 -> key(refresh) { ConvertScreen(null) { refresh++; tab = 0 } }
                    else -> CameraScreen { refresh++ }
                }
            }
        }
        open?.let { m ->
            Surface(Modifier.fillMaxSize(), color = Color.Black) {
                Viewer(m, onClose = { open = null }, onEdit = { edit = it })
            }
        }
        edit?.let { u ->
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                ConvertScreen(u) { edit = null; open = null; refresh++ }
            }
        }
    }
}
