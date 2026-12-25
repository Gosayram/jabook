// Copyright 2026 Jabook Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.jabook.app.jabook.audio.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.jabook.app.jabook.audio.data.local.database.entity.ListeningDayStatEntity
import com.jabook.app.jabook.audio.data.local.database.entity.ListeningSessionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

@Dao
public interface ListeningSessionDao {
    @Upsert
    public suspend fun upsert(session: ListeningSessionEntity)

    @Query("SELECT * FROM listening_sessions WHERE id = :sessionId")
    public suspend fun getById(sessionId: String): ListeningSessionEntity?

    /** Removes a session that never met the minimum-listen credit floor. */
    @Query("DELETE FROM listening_sessions WHERE id = :sessionId")
    public suspend fun discardSession(sessionId: String)

    @Query("SELECT * FROM listening_sessions WHERE ended_at IS NULL ORDER BY started_at DESC LIMIT 1")
    public suspend fun getLatestActiveSession(): ListeningSessionEntity?

    /** Saves what was heard so far in a still open session, so a killed process does not lose it. */
    @Query(
        """
        UPDATE listening_sessions
        SET position_end_ms = :positionEndMs,
            speed_factor = :speedFactor,
            updated_at = :updatedAt
        WHERE id = :sessionId AND ended_at IS NULL
        """,
    )
    public suspend fun checkpointSession(
        sessionId: String,
        positionEndMs: Long,
        speedFactor: Float,
        updatedAt: Long,
    ): Int

    /**
     * Closes sessions a killed process left open, at the time of their last write. A session with a checkpoint counts up
     * to it; one without never reached the credit floor and stays out of the stats as crashed.
     */
    @Query(
        """
        UPDATE listening_sessions
        SET ended_at = updated_at,
            is_crashed = CASE WHEN position_end_ms IS NULL THEN 1 ELSE 0 END,
            position_end_ms = COALESCE(position_end_ms, position_start_ms)
        WHERE ended_at IS NULL
        """,
    )
    public suspend fun closeOpenSessions(): Int

    @Query(
        """
        UPDATE listening_sessions
        SET ended_at = :endedAt,
            position_end_ms = :positionEndMs,
            speed_factor = :speedFactor,
            chapter_index = :chapterIndex,
            updated_at = :updatedAt
        WHERE id = :sessionId
        """,
    )
    public suspend fun finishSession(
        sessionId: String,
        endedAt: Long,
        positionEndMs: Long,
        speedFactor: Float,
        chapterIndex: Int,
        updatedAt: Long,
    ): Int

    @Query("SELECT MAX(ended_at) FROM listening_sessions WHERE book_id = :bookId")
    public suspend fun getLastListeningTimestamp(bookId: String): Long?

    @Query(
        """
        SELECT
            strftime('%Y-%m-%d', started_at / 1000, 'unixepoch', 'localtime') AS day,
            COALESCE(SUM(CASE WHEN ended_at IS NULL THEN 0 ELSE ABS(position_end_ms - position_start_ms) END), 0) AS playTimeMs,
            COALESCE(SUM(CASE
                WHEN ended_at IS NULL THEN 0
                WHEN speed_factor <= 0 THEN ABS(position_end_ms - position_start_ms)
                ELSE CAST(ABS(position_end_ms - position_start_ms) / speed_factor AS INTEGER)
            END), 0) AS contentTimeMs,
            COUNT(*) AS sessionsCount
        FROM listening_sessions
        WHERE started_at >= :fromEpochMs
            AND started_at <= :toEpochMs
            AND is_crashed = 0
        GROUP BY day
        ORDER BY day ASC
        """,
    )
    public fun observeDayStatsInternal(
        fromEpochMs: Long,
        toEpochMs: Long,
    ): Flow<List<ListeningDayStatEntity>>

    public fun observeDayStats(
        fromEpochMs: Long,
        toEpochMs: Long,
    ): Flow<List<ListeningDayStatEntity>> = observeDayStatsInternal(fromEpochMs, toEpochMs).distinctUntilChanged()

    /**
     * Get the distribution of listening sessions by hour of day (0-23).
     * Used to determine the user's most productive listening period.
     */
    @Query(
        """
        SELECT
            CAST(strftime('%H', started_at / 1000, 'unixepoch', 'localtime') AS INTEGER) AS hour,
            COUNT(*) AS sessionCount
        FROM listening_sessions
        WHERE started_at >= :fromEpochMs
            AND started_at <= :toEpochMs
            AND is_crashed = 0
            AND ended_at IS NOT NULL
        GROUP BY hour
        ORDER BY hour ASC
        """,
    )
    public fun observeHourDistribution(
        fromEpochMs: Long,
        toEpochMs: Long,
    ): Flow<List<HourCountEntity>>
}

public data class HourCountEntity(
    val hour: Int,
    val sessionCount: Int,
)
