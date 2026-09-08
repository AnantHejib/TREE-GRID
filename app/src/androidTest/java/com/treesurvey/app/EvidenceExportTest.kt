package com.treesurvey.app

import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.EvidenceExporter
import com.treesurvey.app.domain.model.MeasurementMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class EvidenceExportTest {
    @Test fun annotatedPhotoAndPdfPreserveEvidenceAndCoordinates() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File.createTempFile("export-test", ".jpg", context.cacheDir)
        val pdf = File.createTempFile("report-test", ".pdf", context.cacheDir)
        val bitmap = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawRect(100f, 100f, 300f, 500f, Paint().apply { color = Color.GREEN })
        }
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        bitmap.recycle()
        val record = MeasurementEntity(
            measurementId = UUID.randomUUID().toString(), sessionId = "test", deviceSerial = "PHONE",
            mode = MeasurementMode.DBH, timestampMs = 1788840000000,
            calibrationId = "test", firmwareVersion = "test", modelVersion = "test",
            rangeM = 3f, rangeQuality = 1f, pitchDeg = 0f, rollDeg = 0f, batteryPercent = 100,
            jpegPath = source.absolutePath, derivedValueCm = 28.4f, accepted = true,
            latitude = 18.5204, longitude = 73.8567, locationSource = "manual")
        var photo: Uri? = null
        try {
            val exporter = EvidenceExporter(context)
            val uri = exporter.savePhoto(record)
            photo = uri
            context.contentResolver.openInputStream(uri)!!.use {
                val exif = ExifInterface(it)
                assertEquals(18.5204, exif.latLong!![0], 0.00001)
                assertEquals(73.8567, exif.latLong!![1], 0.00001)
                assertTrue(exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)!!.contains(record.measurementId))
            }
            context.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.IS_PENDING), null, null, null)!!.use {
                assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
            }
            context.contentResolver.openInputStream(uri)!!.use {
                val exported = BitmapFactory.decodeStream(it)!!
                val pixel = exported.getPixel(exported.width / 2, exported.width * 3 / 4)
                assertTrue("Detected region must survive export", Color.green(pixel) > 180 && Color.red(pixel) < 70)
                exported.recycle()
            }
            exporter.saveReport(record, Uri.fromFile(pdf))
            PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use {
                assertEquals(1, it.pageCount)
                it.openPage(0).use { page -> assertEquals(595, page.width); assertEquals(842, page.height) }
            }
        } finally {
            photo?.let { context.contentResolver.delete(it, null, null) }
            source.delete(); pdf.delete()
        }
    }
}
