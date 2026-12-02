package com.replyguard.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [SlaEventEntity::class],
  version = 1,
  exportSchema = false,
)
abstract class ReplyGuardDatabase : RoomDatabase() {
  abstract fun slaEventDao(): SlaEventDao

  companion object {
    @Volatile private var instance: ReplyGuardDatabase? = null

    fun getInstance(context: Context): ReplyGuardDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
              context.applicationContext,
              ReplyGuardDatabase::class.java,
              "reply_guard.db",
            )
              .fallbackToDestructiveMigration(dropAllTables = true)
              .build()
              .also { instance = it }
        }
    }
  }
}
