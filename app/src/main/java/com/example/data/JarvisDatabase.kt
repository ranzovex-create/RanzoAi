package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        MessageEntity::class,
        MemoryItemEntity::class,
        CommandHistoryEntity::class,
        ContactMemoryEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun messageDao(): MessageDao
    abstract fun memoryDao(): MemoryDao

    companion object {
        /** Add one `Migration(from, to)` here for every version bump after 3, together with the change to the entities. */
        val MIGRATIONS: Array<androidx.room.migration.Migration> = arrayOf()

        @Volatile
        private var INSTANCE: JarvisDatabase? = null

        fun getInstance(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "max_memory.db"
                )
                    .addMigrations(*MIGRATIONS)
                    // Only the two schemas that shipped before migrations existed may be rebuilt from scratch (their layout was never
                    // exported, so no migration can be written for them). From version 3 on, memory and chats are NEVER deleted:
                    // every new schema version needs an entry in MIGRATIONS.
                    .fallbackToDestructiveMigrationFrom(1, 2)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
