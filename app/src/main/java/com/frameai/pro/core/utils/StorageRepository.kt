package com.frameai.pro.core.utils

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.frameai.pro.core.model.CapturedPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles MediaStore persistence under DCIM/FrameAI, EXIF metadata writing,
 * and querying recent captured media for the swipe-up gallery sheet.
 */
class StorageRepository(private val context: Context) {

    private val resolver: ContentResolver = context.contentResolver
    private val relativePath = "${Environment.DIRECTORY_DCIM}/FrameAI"
    private val timestampFormat = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)

    data class ExifMetadata(
        val orientation: Int = ExifInterface.ORIENTATION_NORMAL,
        val iso: Int? = null,
        val exposureTimeSec: Double? = null,
        val fNumber: Double? = null,
        val focalLengthMm: Double? = null,
        val whiteBalanceMode: String? = null,
        val flashFired: Boolean = false,
        val filmLookName: String? = null,
        val location: Location? = null
    )

    /**
     * Encodes processed bitmap at JPEG quality 100, writes EXIF metadata cleanly
     * via a temporary file (so ExifInterface always succeeds on all OEM ROMs),
     * and publishes to DCIM/FrameAI.
     */
    suspend fun saveProcessedJpeg(
        bitmap: Bitmap,
        exif: ExifMetadata,
        suffix: String = ""
    ): Uri = withContext(Dispatchers.IO) {
        val displayName = "FRAME_${timestampFormat.format(Date())}${suffix}.jpg"
        val tempFile = File.createTempFile("frameai_", ".jpg", context.cacheDir)
        try {
            tempFile.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
                out.flush()
            }
            writeExifToFile(tempFile, exif)

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.WIDTH, bitmap.width)
                put(MediaStore.Images.Media.HEIGHT, bitmap.height)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore entry for $displayName")

            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: error("Failed to open output stream for $uri")

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Saves raw bytes directly (used for Ultra HDR JPEG passthrough preserving gain map,
     * and for Camera2 DNG RAW files).
     */
    suspend fun saveRawBytes(
        bytes: ByteArray,
        extension: String,
        mimeType: String,
        exif: ExifMetadata? = null
    ): Uri = withContext(Dispatchers.IO) {
        val displayName = "FRAME_${timestampFormat.format(Date())}.$extension"
        val tempFile = if (exif != null && extension == "jpg") {
            File.createTempFile("frameai_raw_", ".jpg", context.cacheDir).also {
                it.writeBytes(bytes)
                writeExifToFile(it, exif)
            }
        } else null

        try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore entry for $displayName")

            resolver.openOutputStream(uri)?.use { out ->
                if (tempFile != null) {
                    FileInputStream(tempFile).use { it.copyTo(out, 64 * 1024) }
                } else {
                    out.write(bytes)
                }
                out.flush()
            } ?: error("Failed to open output stream for $uri")

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } finally {
            tempFile?.delete()
        }
    }

    /**
     * Creates a pending MediaStore entry for direct streaming (e.g., DngCreator output).
     */
    fun createPendingDngUri(): Pair<Uri, String> {
        val displayName = "FRAME_${timestampFormat.format(Date())}.dng"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Unable to allocate MediaStore DNG slot")
        return uri to displayName
    }

    fun finalizePendingUri(uri: Uri) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        resolver.update(uri, values, null, null)
    }

    fun deleteUri(uri: Uri): Boolean = runCatching {
        resolver.delete(uri, null, null) > 0
    }.getOrDefault(false)

    /**
     * Queries the latest photos stored inside DCIM/FrameAI for the gallery thumbnail and viewer.
     */
    suspend fun loadRecentPhotos(limit: Int = 40): List<CapturedPhoto> = withContext(Dispatchers.IO) {
        val result = mutableListOf<CapturedPhoto>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("%DCIM/FrameAI%")
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        runCatching {
            resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val wCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val hCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)

                var count = 0
                while (cursor.moveToNext() && count < limit) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    val name = cursor.getString(nameCol) ?: "IMG"
                    val mime = cursor.getString(mimeCol) ?: "image/jpeg"
                    val isRaw = mime.contains("dng", ignoreCase = true) || name.endsWith(".dng", true)

                    var iso: String? = null
                    var exp: String? = null
                    var fNum: String? = null
                    var focal: String? = null
                    var look: String? = null
                    if (!isRaw) {
                        runCatching {
                            resolver.openInputStream(uri)?.use { stream ->
                                val e = ExifInterface(stream)
                                iso = e.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                                    ?: e.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)
                                exp = e.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let {
                                    if (it >= 1.0) String.format(Locale.US, "%.1fs", it)
                                    else "1/${(1.0 / it).toInt().coerceAtLeast(1)}s"
                                }
                                fNum = e.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" }
                                focal = e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
                                    .takeIf { it > 0 }?.let { String.format(Locale.US, "%.1fmm", it) }
                                look = e.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)
                                    ?.removePrefix("Look:")?.trim()
                            }
                        }
                    }

                    result.add(
                        CapturedPhoto(
                            uri = uri,
                            displayName = name,
                            timestampMs = cursor.getLong(dateCol) * 1000L,
                            mimeType = mime,
                            width = cursor.getInt(wCol),
                            height = cursor.getInt(hCol),
                            sizeBytes = cursor.getLong(sizeCol),
                            isRaw = isRaw,
                            iso = iso,
                            exposureTime = exp,
                            fNumber = fNum,
                            focalLength = focal,
                            filmLook = look
                        )
                    )
                    count++
                }
            }
        }
        result
    }

    private fun writeExifToFile(file: File, meta: ExifMetadata) {
        runCatching {
            val exif = ExifInterface(file.absolutePath)
            val nowExif = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
            exif.setAttribute(ExifInterface.TAG_DATETIME, nowExif)
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, nowExif)
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, nowExif)
            exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER.orEmpty())
            exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL.orEmpty())
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "FrameAI Pro 1.0")
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, meta.orientation.toString())

            meta.iso?.let {
                exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString())
            }
            meta.exposureTimeSec?.let {
                exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, String.format(Locale.US, "%.6f", it))
            }
            meta.fNumber?.let {
                exif.setAttribute(ExifInterface.TAG_F_NUMBER, String.format(Locale.US, "%.2f", it))
            }
            meta.focalLengthMm?.let {
                val num = (it * 100).toInt().coerceAtLeast(1)
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "$num/100")
            }
            meta.whiteBalanceMode?.let {
                val wbTag = if (it.equals("AUTO", true)) "0" else "1"
                exif.setAttribute(ExifInterface.TAG_WHITE_BALANCE, wbTag)
            }
            exif.setAttribute(ExifInterface.TAG_FLASH, if (meta.flashFired) "1" else "0")
            meta.filmLookName?.let {
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "Look: $it")
            }
            meta.location?.let { loc ->
                exif.setGpsInfo(loc)
            }
            exif.saveAttributes()
        }
    }

    companion object {
        fun copyBitmapToJpegBytes(bitmap: Bitmap, quality: Int = 100): ByteArray {
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            return stream.toByteArray()
        }
    }
}
