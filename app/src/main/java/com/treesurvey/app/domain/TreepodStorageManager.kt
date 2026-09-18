package com.treesurvey.app.domain

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "TreepodStorageManager"
const val TREEPOD_CAPTURE_FOLDER = "Treepod_Capture"

/**
 * Manages saving images directly into the dedicated user-accessible [Treepod_Capture] folder
 * on the phone (inside Pictures/Treepod_Capture).
 *
 * Indexed via MediaStore so images appear immediately in Google Photos, Samsung Gallery,
 * and Android File Managers without requiring special storage permissions.
 */
object TreepodStorageManager {

    /**
     * Save a raw JPEG byte array captured from TreePod ESP32 hardware directly into the phone's
     * [Treepod_Capture] folder.
     *
     * @param context Application context
     * @param jpegBytes Raw JPEG byte array from ESP32 camera
     * @param measurementId Unique ID for the measurement session
     * @param suffix Optional filename suffix, e.g. "raw", "dbh_annotated", "trunk_mask"
     * @return Absolute path to the saved image in app storage, guaranteed to exist for internal use
     */
    fun saveCapturedImage(
        context: Context,
        jpegBytes: ByteArray,
        measurementId: String,
        suffix: String = "raw"
    ): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val displayName = "Treepod_${measurementId}_${suffix}_$timestamp.jpg"

        // 1. Ensure private app-accessible backup copy exists
        val privateDir = File(context.filesDir, TREEPOD_CAPTURE_FOLDER).apply { mkdirs() }
        val privateFile = File(privateDir, displayName)
        try {
            FileOutputStream(privateFile).use { it.write(jpegBytes) }
            tagExif(context, privateFile)
        } catch (e: Exception) {
            Log.e(TAG, "Error saving private image copy: ${e.message}", e)
        }

        // 2. Save directly to public MediaStore Pictures/Treepod_Capture
        try {
            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.DATE_ADDED, System.currentTimeMillis() / 1000)
                put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$TREEPOD_CAPTURE_FOLDER"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri: Uri? = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(jpegBytes)
                    outputStream.flush()
                }
                contentValues.clear()
                contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
                Log.i(TAG, "Image saved to MediaStore: Pictures/$TREEPOD_CAPTURE_FOLDER/$displayName ($uri)")
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore insert warning: ${e.message}")
        }

        // 3. Also write directly to external public directory if accessible
        try {
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                TREEPOD_CAPTURE_FOLDER
            )
            if (!publicDir.exists()) publicDir.mkdirs()
            val publicFile = File(publicDir, displayName)
            FileOutputStream(publicFile).use { it.write(jpegBytes) }
            tagExif(context, publicFile)
        } catch (e: Exception) {
            Log.d(TAG, "Direct public filesystem write skipped: ${e.message}")
        }

        return privateFile.absolutePath
    }

    /**
     * Save a Bitmap (such as annotated DBH result or mask) into the [Treepod_Capture] folder.
     */
    fun saveCapturedBitmap(
        context: Context,
        bitmap: Bitmap,
        measurementId: String,
        suffix: String = "dbh_annotated",
        quality: Int = 92
    ): String {
        val stream = java.io.ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        val bytes = stream.toByteArray()
        return saveCapturedImage(context, bytes, measurementId, suffix)
    }

    private fun tagExif(context: Context, file: File) {
        try {
            val loc = SurveyLocationTracker.getCurrentOrLastKnown(context)
            if (loc != null) {
                ExifInterface(file).apply {
                    setLatLong(loc.latitude, loc.longitude)
                    setAttribute(
                        ExifInterface.TAG_DATETIME_ORIGINAL,
                        SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
                    )
                    setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "TreePod Survey Capture")
                    saveAttributes()
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Exif tagging skipped: ${e.message}")
        }
    }
}
