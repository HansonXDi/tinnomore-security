package com.tinnomore.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Additive upgrades for the earlier local schema; never discard accounts or clinical history. */
object LegacyDatabaseMigrations {
    val all: Array<Migration> = (2..5).map { old -> object: Migration(old,6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val columns=mutableSetOf<String>()
            db.query("PRAGMA table_info(therapy_sessions)").use { cursor ->
                val name=cursor.getColumnIndexOrThrow("name")
                while(cursor.moveToNext()) columns.add(cursor.getString(name))
            }
            if("widthOctaves" !in columns) db.execSQL("ALTER TABLE therapy_sessions ADD COLUMN widthOctaves REAL NOT NULL DEFAULT 1.0")
            if("noiseType" !in columns) db.execSQL("ALTER TABLE therapy_sessions ADD COLUMN noiseType TEXT NOT NULL DEFAULT 'PINK'")
            db.execSQL("""CREATE TABLE IF NOT EXISTS `therapy_profiles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `patientId` INTEGER NOT NULL, `name` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `colorHex` TEXT NOT NULL, `notchFrequency` INTEGER NOT NULL, `widthOctaves` REAL NOT NULL, `intensityDb` REAL NOT NULL, `noiseType` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS `patient_specialist_assignments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `patientId` INTEGER NOT NULL, `specialistId` INTEGER NOT NULL, FOREIGN KEY(`patientId`) REFERENCES `users`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`specialistId`) REFERENCES `users`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )""")
            db.execSQL("""CREATE UNIQUE INDEX IF NOT EXISTS `index_patient_specialist_assignments_patientId_specialistId` ON `patient_specialist_assignments` (`patientId`, `specialistId`)""")
            db.execSQL("""CREATE INDEX IF NOT EXISTS `index_patient_specialist_assignments_specialistId` ON `patient_specialist_assignments` (`specialistId`)""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS `medications` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `patientId` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `name` TEXT NOT NULL, `dose` TEXT, `notes` TEXT)""")
        }
    } }.toTypedArray()
}
