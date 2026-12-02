package com.replyguard.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [SlaEventEntity::class],
  version = 2,
  exportSchema = false,
)
abstract class ReplyGuardDatabase : RoomDatabase() {
  abstract fun slaEventDao(): SlaEventDao

  companion object {
    @Volatile private var instance: ReplyGuardDatabase? = null

    val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sla_events_new (
              id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              personKey TEXT NOT NULL,
              timestampMs INTEGER NOT NULL,
              triggerReason TEXT NOT NULL,
              source TEXT NOT NULL,
              outcome TEXT NOT NULL,
              responseTimeSeconds INTEGER,
              metSla INTEGER
            )
            """.trimIndent()
          )
          db.execSQL(
            """
            INSERT INTO sla_events_new (
              id, personKey, timestampMs, triggerReason, source, outcome, responseTimeSeconds, metSla
            )
            SELECT
              id, LOWER(TRIM(personKey)), timestampMs, triggerReason, source, outcome, responseTimeSeconds, metSla
            FROM sla_events
            """.trimIndent()
          )
          db.execSQL("DROP TABLE sla_events")
          db.execSQL("ALTER TABLE sla_events_new RENAME TO sla_events")
          db.execSQL("CREATE INDEX IF NOT EXISTS index_sla_events_personKey ON sla_events(personKey)")
          db.execSQL("CREATE INDEX IF NOT EXISTS index_sla_events_timestampMs ON sla_events(timestampMs)")
        }
      }

    fun getInstance(context: Context): ReplyGuardDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
              context.applicationContext,
              ReplyGuardDatabase::class.java,
              "reply_guard.db",
            )
              .addMigrations(MIGRATION_1_2)
              .build()
              .also { instance = it }
        }
    }
  }
}
