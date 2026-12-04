package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File

@Database(
    entities = [
        ProjectEntity::class,
        ScanResultEntity::class,
        ToolchainEntity::class,
        DownloadEntity::class,
        BuildEntity::class,
        BuildLogEntity::class,
        ArtifactEntity::class,
        SettingsEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MinazDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun scanResultDao(): ScanResultDao
    abstract fun toolchainDao(): ToolchainDao
    abstract fun downloadDao(): DownloadDao
    abstract fun buildDao(): BuildDao
    abstract fun buildLogDao(): BuildLogDao
    abstract fun artifactDao(): ArtifactDao
    abstract fun settingsDao(): SettingsDao

    companion object {
        private const val DB_NAME = "minaz_apk_builder.db"

        @Volatile
        private var INSTANCE: MinazDatabase? = null

        fun getInstance(context: Context): MinazDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MinazDatabase::class.java,
                    DB_NAME
                )
                    .enableMultiInstanceInvalidation()
                    .build()
                    .also { INSTANCE = it }
            }
        }

        fun backupDatabase(context: Context, destinationFile: File): Boolean {
            val dbFile = context.getDatabasePath(DB_NAME)
            if (!dbFile.exists()) return false
            dbFile.copyTo(destinationFile, overwrite = true)
            return true
        }
    }
}
