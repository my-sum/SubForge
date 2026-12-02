package com.subforge.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProjectEntity::class,
        CueEntity::class,
        CustomModelEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SubForgeDatabase : RoomDatabase() {
    abstract fun dao(): SubForgeDao

    companion object {
        @Volatile
        private var instance: SubForgeDatabase? = null

        fun getInstance(context: Context): SubForgeDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SubForgeDatabase::class.java,
                    "subforge.db"
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also { instance = it }
            }
    }
}
