package com.replyguard.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SlaEventDao {

  @Insert
  suspend fun insert(event: SlaEventEntity)

  @Query("SELECT * FROM sla_events ORDER BY timestampMs DESC LIMIT :limit")
  fun observeRecentEvents(limit: Int = 50): Flow<List<SlaEventEntity>>

  @Query(
    """
    SELECT
      personKey AS personKey,
      MAX(personName) AS personName,
      COUNT(*) AS totalTracked,
      SUM(CASE WHEN metSla = 1 THEN 1 ELSE 0 END) AS metCount,
      SUM(CASE WHEN metSla = 0 THEN 1 ELSE 0 END) AS missedCount,
      CAST(AVG(COALESCE(responseTimeSeconds, 0)) AS INTEGER) AS avgResponseSeconds
    FROM sla_events
    WHERE metSla IS NOT NULL
    GROUP BY personKey
    ORDER BY missedCount DESC, totalTracked DESC
    """
  )
  fun observePerPersonSlaSummary(): Flow<List<PersonSlaSummary>>

  @Query("DELETE FROM sla_events")
  suspend fun clearAll()
}
