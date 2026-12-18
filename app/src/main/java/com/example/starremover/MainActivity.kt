package com.example.starremover

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CancellationException

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(11, 16, 24)
        window.navigationBarColor = android.graphics.Color.rgb(11, 16, 24)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF63D6E5), secondary = Color(0xFF63D6E5), background = Color(0xFF0B1018), surface = Color(0xFF151E2A), onSurface = Color(0xFFF2F6FA), onBackground = Color(0xFFF2F6FA), surfaceVariant = Color(0xFF1B2837), onSurfaceVariant = Color(0xFF9AAABD))) { App() } }
    }
}

private const val MAX_PIXELS = 20_000_000L

private fun preview(b: Bitmap, max: Int = 1600): Bitmap {
    val s = max.toFloat() / maxOf(b.width, b.height)
    if (s >= 1f) return b
    return Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true)
}

private fun decodeCapped(ctx: Context, uri: Uri): Pair<Bitmap, Int> {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while ((bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > MAX_PIXELS) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bmp = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts)!! }
    return bmp to sample
}

private enum class ExportFormat(val label: String, val extension: String, val mime: String) {
    PNG("PNG", "png", "image/png"),
    JPEG("JPEG", "jpg", "image/jpeg"),
    TIFF("TIFF", "tif", "image/tiff")
}

private fun saveToGallery(ctx: Context, bmp: Bitmap, name: String, format: ExportFormat): Boolean {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.${format.extension}")
        put(MediaStore.Images.Media.MIME_TYPE, format.mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/StarRemover")
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        val output = ctx.contentResolver.openOutputStream(uri) ?: return false
        output.use {
            when (format) {
                ExportFormat.PNG -> bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                ExportFormat.JPEG -> bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
                ExportFormat.TIFF -> writeTiffRgb8(bmp, it)
            }
        }
        true
    } catch (e: Throwable) {
        ctx.contentResolver.delete(uri, null, null)
        throw e
    }
}

/** Writes a baseline little-endian TIFF with uncompressed 8-bit RGB pixels. */
private fun writeTiffRgb8(bitmap: Bitmap, output: java.io.OutputStream) {
    val width = bitmap.width
    val height = bitmap.height
    val pixelBytes = width.toLong() * height.toLong() * 3L
    require(pixelBytes <= 0xFFFFFFFFL - 256L) { "Gambar terlalu besar untuk TIFF klasik." }

    val entryCount = 11
    val ifdOffset = 8
    val bitsOffset = ifdOffset + 2 + entryCount * 12 + 4
    val pixelOffset = bitsOffset + 6
    val rowBytes = width * 3
    val pixels = IntArray(width)
    val row = ByteArray(rowBytes)

    fun u16(v: Int) { output.write(v and 0xFF); output.write((v ushr 8) and 0xFF) }
    fun u32(v: Long) {
        output.write((v and 0xFF).toInt())
        output.write(((v ushr 8) and 0xFF).toInt())
        output.write(((v ushr 16) and 0xFF).toInt())
        output.write(((v ushr 24) and 0xFF).toInt())
    }
    fun entry(tag: Int, type: Int, count: Long, value: Long) {
        u16(tag); u16(type); u32(count); u32(value)
    }

    output.write('I'.code); output.write('I'.code); u16(42); u32(ifdOffset.toLong())
    u16(entryCount)
    entry(256, 4, 1, width.toLong())
    entry(257, 4, 1, height.toLong())
    entry(258, 3, 3, bitsOffset.toLong())
    entry(259, 3, 1, 1)
    entry(262, 3, 1, 2)
    entry(273, 4, 1, pixelOffset.toLong())
    entry(277, 3, 1, 3)
    entry(278, 4, 1, height.toLong())
    entry(279, 4, 1, pixelBytes)
    entry(284, 3, 1, 1)
    entry(274, 3, 1, 1)
    u32(0)
    u16(8); u16(8); u16(8)

    for (y in 0 until height) {
        bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
        var p = 0
        for (x in 0 until width) {
            val color = pixels[x]
            row[p++] = ((color ushr 16) and 0xFF).toByte()
            row[p++] = ((color ushr 8) and 0xFF).toByte()
            row[p++] = (color and 0xFF).toByte()
        }
        output.write(row)
    }
}


@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val modelFile = remember { File(ctx.filesDir, "model.onnx") }
    val pm = remember { ctx.getSystemService(PowerManager::class.java) }

    var modelReady by remember { mutableStateOf(modelFile.exists()) }
    var imageUri by remember { mutableStateOf<Uri?>(null) }
    var origPreview by remember { mutableStateOf<Bitmap?>(null) }
    var resultPreview by remember { mutableStateOf<Bitmap?>(null) }
    var result by remember { mutableStateOf<Bitmap?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var starsOnly by remember { mutableStateOf(false) }
    var exportFormat by remember { mutableStateOf(ExportFormat.PNG) }
    var showOriginal by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf(Profile.SEIMBANG) }
    var job by remember { mutableStateOf<Job?>(null) }

    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            status = "Menyalin model..."
            withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)?.use { i ->
                    modelFile.outputStream().use { o -> i.copyTo(o) }
                }
            }
            modelReady = modelFile.exists()
            status = "Model siap."
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            imageUri = uri
            result = null; resultPreview = null; progress = 0f
            origPreview = withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)?.use { s ->
                    BitmapFactory.decodeStream(s, null, BitmapFactory.Options().apply { inSampleSize = 4 })
                        ?.let { preview(it) }
                }
            }
            status = "Gambar dimuat."
        }
    }

    fun run() {
        val uri = imageUri ?: return
        val prof = profile
        job = scope.launch {
            busy = true; progress = 0f; status = "Memuat gambar..."
            result = null; resultPreview = null
            try {
                val (full, small, sample) = withContext(Dispatchers.Default) {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    try {
                        val (bmp, sample) = decodeCapped(ctx, uri)
                        status = "Memuat model..."
                        StarRemover.create(modelFile.absolutePath, prof).use { sr ->
                            status = "Memproses (tile ${sr.tile}px, mode ${prof.label})..."
                            val out = sr.process(
                                bmp, starsOnly,
                                thermalStatus = { pm.currentThermalStatus },
                                isCancelled = { !isActive },
                                onStatus = { status = it },
                                onProgress = { progress = it }
                            )
                            bmp.recycle()
                            Triple(out, preview(out), sample)
                        }
                    } finally {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
                    }
                }
                result = full; resultPreview = small
                status = if (sample > 1) "Selesai (gambar diperkecil ${sample}x agar hemat memori)." else "Selesai."
            } catch (e: CancellationException) {
                status = "Dibatalkan."
            } catch (e: Throwable) {
                status = "Gagal: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF0B1018)).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp).statusBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Box(Modifier.size(48.dp).background(Color(0xFF1B2837), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) { Text("✦", color = Color(0xFF63D6E5), style = MaterialTheme.typography.headlineMedium) }; Column(Modifier.weight(1f)) { Text("STAR REMOVER", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp); Text("Astrophotography image tool", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AAABD)) }; Text(if (modelReady) "READY" else "SETUP", color = Color(0xFF63D6E5), style = MaterialTheme.typography.labelSmall) }
        OutlinedButton(onClick = { pickModel.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (modelReady) "Model terpasang · ganti model .onnx" else "1. Pilih file model StarNet (.onnx)")
        }
        OutlinedButton(onClick = { pickImage.launch("image/*") }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text("2. Pilih gambar astro")
        }
        Text("MODE PERFORMA", style = MaterialTheme.typography.labelLarge, color = Color(0xFF63D6E5), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Profile.values().forEach { p ->
                FilterChip(selected = profile == p, onClick = { profile = p }, enabled = !busy, label = { Text(p.label) })
            }
        }
        Text(
            when (profile) {
                Profile.HEMAT -> "2 thread + jeda panjang. Paling adem, paling lama."
                Profile.SEIMBANG -> "3 thread + jeda singkat. Disarankan."
                Profile.CEPAT -> "4 thread tanpa jeda. Tercepat, HP bisa hangat."
            },
            style = MaterialTheme.typography.bodySmall
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = starsOnly, onCheckedChange = { starsOnly = it }, enabled = !busy)
            Spacer(Modifier.width(8.dp))
            Text("Ekspor stars-only", fontWeight = FontWeight.Medium)
        }
        if (!busy) {
            Button(onClick = { run() }, enabled = modelReady && imageUri != null, modifier = Modifier.fillMaxWidth()) {
                Text("Hapus bintang", fontWeight = FontWeight.Bold)
            }
        } else {
            Button(
                onClick = { job?.cancel() },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Batalkan") }
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
        val shown = if (showOriginal || resultPreview == null) origPreview else resultPreview
        shown?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        }
        if (resultPreview != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = showOriginal, onCheckedChange = { showOriginal = it })
                Spacer(Modifier.width(8.dp))
                Text("Tampilkan gambar asli")
            }
            Text("FORMAT EKSPOR", style = MaterialTheme.typography.labelLarge, color = Color(0xFF63D6E5), fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.values().forEach { format ->
                    FilterChip(
                        selected = exportFormat == format,
                        onClick = { exportFormat = format },
                        label = { Text(format.label) }
                    )
                }
            }
            Button(
                onClick = {
                    val image = result ?: return@Button
                    val selectedFormat = exportFormat
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                saveToGallery(ctx, image, "starremover_${System.currentTimeMillis()}", selectedFormat)
                            }
                            Toast.makeText(ctx, if (ok) "Tersimpan sebagai ${selectedFormat.label} di Pictures/StarRemover" else "Gagal menyimpan", Toast.LENGTH_LONG).show()
                        } catch (e: Throwable) {
                            Toast.makeText(ctx, "Ekspor gagal: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Ekspor hasil · ${exportFormat.label}") }
        }
    }
}