package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WebVisitEntity::class,
        AppSessionEntity::class,
        AppNotificationEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class PersonaDatabase : RoomDatabase() {
    abstract fun webVisitDao(): WebVisitDao
    abstract fun appSessionDao(): AppSessionDao
    abstract fun appNotificationDao(): AppNotificationDao

    companion object {
        @Volatile
        private var INSTANCE: PersonaDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_notifications` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `notificationKey` TEXT NOT NULL,
                        `packageName` TEXT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `subText` TEXT NOT NULL,
                        `channelId` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `postedTimestamp` INTEGER NOT NULL,
                        `capturedTimestamp` INTEGER NOT NULL,
                        `isGroupSummary` INTEGER NOT NULL,
                        `isOngoing` INTEGER NOT NULL,
                        `dedupeKey` TEXT NOT NULL,
                        `isSynced` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_app_notifications_packageName` ON `app_notifications` (`packageName`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_app_notifications_postedTimestamp` ON `app_notifications` (`postedTimestamp`)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_app_notifications_dedupeKey` ON `app_notifications` (`dedupeKey`)"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `lastUpdatedTimestamp` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "UPDATE `app_notifications` SET `lastUpdatedTimestamp` = `postedTimestamp` WHERE `lastUpdatedTimestamp` = 0"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `interactionStatus` TEXT NOT NULL DEFAULT 'active'"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `clickedTimestamp` INTEGER"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `dismissedTimestamp` INTEGER"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `targetUrl` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `previewLinksRaw` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `previewImageDataUrl` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `previewImageType` TEXT NOT NULL DEFAULT 'none'"
                )
                db.execSQL(
                    "ALTER TABLE `app_notifications` ADD COLUMN `previewImageUri` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_app_notifications_notificationKey` ON `app_notifications` (`notificationKey`)"
                )
            }
        }

        fun getInstance(context: Context): PersonaDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    PersonaDatabase::class.java,
                    "persona_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
