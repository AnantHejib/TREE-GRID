package com.treesurvey.app.data.repository

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.treesurvey.app.data.db.MeasurementEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** Exports the processed JPEG, preserving the detector's annotated region (never the raw capture). */
class EvidenceExporter(private val context: Context) {
    private fun date(m: MeasurementEntity) = SimpleDateFormat("dd MMM yyyy HH:mm:ss z", Locale.getDefault()).format(Date(m.timestampMs))

    private fun lines(m: MeasurementEntity) = listOf(
        "TreeGrid | DBH %.1f cm | Confidence %d%%".format(Locale.US, m.derivedValueCm, m.confidencePercent),
        date(m) + if (m.accepted) " | Accepted" else " | Unaccepted capture",
        if (m.latitude != null && m.longitude != null) "Location %.6f, %.6f".format(Locale.US, m.latitude, m.longitude) else "Location not recorded",
        if (m.locationSource == "manual") "Tree position: manually entered; accuracy unverified"
        else if (m.latitude != null) "Phone position estimate | GPS accuracy +/- %.0f m".format(Locale.US, m.locationAccuracyM ?: 0f)
        else "No geotag is attached to this image",
        "Range %.2f m | Quality flags 0x%02X".format(Locale.US, m.rangeM, m.qualityFlags),
        "Survey ID: ${m.measurementId}"
    )

    private fun readImage(path: String): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Evidence image is unavailable on this phone." }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2400) sample *= 2
        return requireNotNull(BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }))
    }

    suspend fun savePhoto(m: MeasurementEntity): Uri = withContext(Dispatchers.IO) {
        val original = readImage(m.jpegPath)
        val width = maxOf(original.width, 1000)
        val imageHeight = (original.height.toFloat() * width / original.width).toInt()
        val fontSize = width / 48f
        val lineHeight = fontSize * 1.5f
        val bitmap = Bitmap.createBitmap(width, imageHeight + (lineHeight * 7.5f).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(original, null, Rect(0, 0, width, imageHeight), Paint(Paint.FILTER_BITMAP_FLAG))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(25, 40, 35); textSize = fontSize }
        lines(m).forEachIndexed { i, line -> canvas.drawText(line, fontSize, imageHeight + lineHeight * (i + 1.4f), paint) }
        val temporary = File.createTempFile("treegrid-export-", ".jpg", context.cacheDir)
        var uri: Uri? = null
        try {
            temporary.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            ExifInterface(temporary).apply {
                if (m.latitude != null && m.longitude != null) setLatLong(m.latitude, m.longitude)
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(m.timestampMs)))
                setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, lines(m).joinToString(" | "))
                saveAttributes()
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "TreeGrid_${m.measurementId}_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.DATE_TAKEN, m.timestampMs)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TreeGrid")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val inserted = requireNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            uri = inserted
            requireNotNull(context.contentResolver.openOutputStream(inserted)).use { output -> temporary.inputStream().use { it.copyTo(output) } }
            check(context.contentResolver.update(inserted, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) == 1)
            inserted
        } catch (e: Exception) {
            uri?.let { context.contentResolver.delete(it, null, null) }
            throw e
        } finally { original.recycle(); bitmap.recycle(); temporary.delete() }
    }

    /** The system document picker chooses the destination; no broad storage permission. */
    suspend fun saveReport(m: MeasurementEntity, destination: Uri) = withContext(Dispatchers.IO) {
        val image = readImage(m.jpegPath)
        val pdf = PdfDocument()
        try {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            val canvas = page.canvas
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 22f; typeface = Typeface.DEFAULT_BOLD }
            canvas.drawText("Tree survey report", 36f, 48f, paint)
            paint.textSize = 11f; paint.typeface = Typeface.DEFAULT
            lines(m).forEachIndexed { i, line -> canvas.drawText(line, 36f, 80f + i * 19f, paint) }
            val scale = minOf(523f / image.width, 530f / image.height)
            val w = image.width * scale; val h = image.height * scale
            canvas.drawBitmap(image, null, RectF((595-w)/2, 210f, (595+w)/2, 210f+h), Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.drawText("Annotated detection evidence. Verify calibration before relying on measurements.", 36f, 784f, paint)
            if (m.latitude != null && m.locationSource != "manual") canvas.drawText("GPS marks the phone position, not a survey-grade tree coordinate.", 36f, 802f, paint)
            pdf.finishPage(page)
            requireNotNull(context.contentResolver.openOutputStream(destination, "wt")).use(pdf::writeTo)
        } finally { pdf.close(); image.recycle() }
    }
}
