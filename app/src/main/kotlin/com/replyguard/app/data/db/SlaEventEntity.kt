package com.replyguard.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "sla_events",
  indices = [Index(value = ["personKey"]), Index(value = ["timestampMs"])],
)
data class SlaEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val personKey: String,
  val personName: String,
  val timestampMs: Long,
  val triggerReason: String,
  val source: String,
  val outcome: String,
  val responseTimeSeconds: Long?,
  val metSla: Boolean?,
)

data class PersonSlaSummary(
  val personKey: String,
  val personName: String,
  val totalTracked: Int,
  val metCount: Int,
  val missedCount: Int,
  val avgResponseSeconds: Long,
)
