package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        WebVisitEntity::class,
        AppSessionEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class PersonaDatabase : RoomDatabase() {
    abstract fun webVisitDao(): WebVisitDao
    abstract fun appSessionDao(): AppSessionDao

    companion object {
        @Volatile
        private var INSTANCE: PersonaDatabase? = null

        fun getInstance(context: Context): PersonaDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    PersonaDatabase::class.java,
                    "persona_database"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
