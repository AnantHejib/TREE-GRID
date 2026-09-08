package com.treesurvey.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.treesurvey.app.data.db.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SurveyMigrationTest {
    @Test fun versionOneRecordsSurviveLocationMigration() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            old.execSQL("""CREATE TABLE measurements (
                measurementId TEXT NOT NULL PRIMARY KEY, sessionId TEXT NOT NULL,
                deviceSerial TEXT NOT NULL, mode TEXT NOT NULL, timestampMs INTEGER NOT NULL,
                calibrationId TEXT NOT NULL, firmwareVersion TEXT NOT NULL, modelVersion TEXT NOT NULL,
                rangeM REAL NOT NULL, rangeQuality REAL NOT NULL, pitchDeg REAL NOT NULL,
                rollDeg REAL NOT NULL, batteryPercent INTEGER NOT NULL, rawAnglesJson TEXT NOT NULL,
                jpegPath TEXT NOT NULL, thumbnailPath TEXT NOT NULL, derivedValueCm REAL NOT NULL,
                confidencePercent INTEGER NOT NULL, qualityFlags INTEGER NOT NULL,
                accepted INTEGER NOT NULL, processingDurationMs INTEGER NOT NULL, algorithmVersion TEXT NOT NULL)""")
            old.execSQL("""INSERT INTO measurements VALUES (
                'legacy-tree', 'session', 'PHONE', 'DBH', 1788840000000, 'cal', '1', '1',
                3, 1, 0, 0, 100, '', '/existing/photo.jpg', '', 28.4, 85, 0, 1, 50, '1')""")
            old.version = 1
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_1_2).build()
        try {
            val record = db.measurementDao().getById("legacy-tree")!!
            assertEquals(28.4f, record.derivedValueCm, 0.001f)
            assertEquals("/existing/photo.jpg", record.jpegPath)
            assertTrue(record.accepted)
            assertNull(record.latitude)
            assertNull(record.longitude)
            db.measurementDao().insert(record.copy(latitude = 18.52, longitude = 73.85, locationSource = "manual"))
            assertEquals(18.52, db.measurementDao().getById("legacy-tree")!!.latitude!!, 0.00001)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
