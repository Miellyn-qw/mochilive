package com.mochi.live

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

data class Media(val uri: Uri, val isVideo: Boolean, val date: Long, val live: Boolean, val name: String)

/** Google Motion Photo: JPEG + XMP metadata + MP4 appended at the end of the file. */
object MotionPhoto {
    private fun xmp(videoLen: Long, ptsUs: Long): ByteArray {
        val s = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description rdf:about="" xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" xmlns:Container="http://ns.google.com/photos/1.0/container/" xmlns:Item="http://ns.google.com/photos/1.0/container/item/" GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1" GCamera:MotionPhotoPresentationTimestampUs="$ptsUs" GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="$videoLen" GCamera:MicroVideoPresentationTimestampUs="$ptsUs"><Container:Directory><rdf:Seq><rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/></rdf:li><rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLen" Item:Padding="0"/></rdf:li></rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>"""
        return s.toByteArray(Charsets.UTF_8)
    }

    fun build(jpeg: ByteArray, video: File, out: OutputStream, ptsUs: Long) {
        val x = xmp(video.length(), ptsUs)
        val hdr = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
        val len = 2 + hdr.size + x.size
        out.write(0xFF); out.write(0xD8)
        out.write(0xFF); out.write(0xE1); out.write(len shr 8); out.write(len and 0xFF)
        out.write(hdr); out.write(x)
        out.write(jpeg, 2, jpeg.size - 2)
        video.inputStream().use { it.copyTo(out) }
    }

    fun isMotion(cr: ContentResolver, uri: Uri): Boolean = try {
        cr.openInputStream(uri)?.use { ins ->
            val b = ByteArray(65536)
            val n = ins.read(b)
            n > 0 && String(b, 0, n, Charsets.ISO_8859_1).let { it.contains("MotionPhoto") || it.contains("MicroVideo") }
        } ?: false
    } catch (e: Exception) { false }

    fun extract(cr: ContentResolver, uri: Uri, out: File): Boolean {
        val b = cr.openInputStream(uri)?.use { it.readBytes() } ?: return false
        var p = -1
        for (i in 8 until b.size - 8) {
            if (b[i] == 'f'.code.toByte() && b[i + 1] == 't'.code.toByte() && b[i + 2] == 'y'.code.toByte() && b[i + 3] == 'p'.code.toByte()) { p = i - 4; break }
        }
        if (p < 0) return false
        out.outputStream().use { it.write(b, p, b.size - p) }
        return true
    }
}

object Saver {
    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun insert(ctx: Context, base: Uri, name: String, mime: String, dir: String, write: (OutputStream) -> Unit): Uri? {
        val cr = ctx.contentResolver
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(base, cv) ?: return null
        cr.openOutputStream(uri)?.use(write) ?: return null
        cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
        cr.update(uri, cv, null, null)
        return uri
    }

    fun saveMotion(ctx: Context, jpeg: ByteArray, video: File, ptsUs: Long): Uri? =
        insert(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "MOCHI_${stamp()}.jpg", "image/jpeg", "Pictures/MochiLive") {
            MotionPhoto.build(jpeg, video, it, ptsUs)
        }

    fun saveVideo(ctx: Context, f: File): Uri? =
        insert(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "MOCHI_${stamp()}.mp4", "video/mp4", "Movies/MochiLive") {
            f.inputStream().use { i -> i.copyTo(it) }
        }
}

object Tools {
    fun durationMs(ctx: Context, uri: Uri): Long = try {
        val r = MediaMetadataRetriever(); r.setDataSource(ctx, uri)
        val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
        r.release(); d
    } catch (e: Exception) { 0L }

    fun frameAt(ctx: Context, uri: Uri, ms: Long): Bitmap? = try {
        val r = MediaMetadataRetriever(); r.setDataSource(ctx, uri)
        val b = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        r.release(); b
    } catch (e: Exception) { null }

    fun loadBitmap(ctx: Context, uri: Uri): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (e: Exception) { null }

    fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()

    /** Trim a video segment to an H.264 MP4 using Media3 Transformer. Must be called from the main thread. */
    suspend fun trim(ctx: Context, src: Uri, startMs: Long, endMs: Long, out: File): Boolean =
        suspendCancellableCoroutine { cont ->
            val item = MediaItem.Builder().setUri(src)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs).setEndPositionMs(endMs).build()
                ).build()
            val edited = EditedMediaItem.Builder(item).build()
            val t = Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(true)
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (cont.isActive) cont.resume(false)
                    }
                }).build()
            out.delete()
            t.start(edited, out.absolutePath)
            cont.invokeOnCancellation { t.cancel() }
        }
}

object Repo {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Fast: only reads MediaStore rows, no file reads. */
    suspend fun load(cr: ContentResolver): List<Media> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Media>()
        fun scan(base: Uri, video: Boolean, limit: Int) {
            val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DISPLAY_NAME)
            cr.query(base, proj, null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                var n = 0
                while (c.moveToNext() && n < limit) {
                    val uri = ContentUris.withAppendedId(base, c.getLong(0))
                    out += Media(uri, video, c.getLong(1), !video && cache[uri.toString()] == true, c.getString(2) ?: "")
                    n++
                }
            }
        }
        scan(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, 1000)
        scan(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, 500)
        out.sortedByDescending { it.date }
    }

    /** Slow part, run in background: finds Motion Photos in batches (newest first) and reports progress. */
    suspend fun detect(cr: ContentResolver, list: List<Media>, onUpdate: (List<Media>) -> Unit) = withContext(Dispatchers.IO) {
        val todo = list.filter { !it.isVideo && !cache.containsKey(it.uri.toString()) }
        for (chunk in todo.chunked(32)) {
            chunk.map { m -> async { cache[m.uri.toString()] = MotionPhoto.isMotion(cr, m.uri) } }.awaitAll()
            val upd = list.map { if (it.isVideo) it else it.copy(live = cache[it.uri.toString()] == true) }
            withContext(Dispatchers.Main) { onUpdate(upd) }
        }
    }
}
