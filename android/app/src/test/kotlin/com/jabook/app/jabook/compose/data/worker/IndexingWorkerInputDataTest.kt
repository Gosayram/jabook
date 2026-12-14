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

package com.jabook.app.jabook.compose.data.worker

import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import org.junit.Assert.assertEquals
import org.junit.Test

class IndexingWorkerInputDataTest {
    @Test
    fun `parseForumIds returns sanitized comma separated forum ids`() {
        val parsed = IndexingWorker.parseForumIds(" 574, 1036 ,,400 ")

        assertEquals("574,1036,400", parsed)
    }

    @Test
    fun `parseForumIds falls back when value is absent`() {
        val parsed = IndexingWorker.parseForumIds(null)

        assertEquals(RutrackerApi.AUDIOBOOKS_FORUM_IDS, parsed)
    }

    @Test
    fun `parseForumIds falls back when value is invalid`() {
        val parsed = IndexingWorker.parseForumIds("574,not-a-forum,400")

        assertEquals(RutrackerApi.AUDIOBOOKS_FORUM_IDS, parsed)
    }

    @Test
    fun `Rutor in the choice is left to the snapshot, the crawl keeps the RuTracker forums`() {
        assertEquals("574,400", IndexingWorker.parseForumIds("574,r11,400"))
        // Only Rutor chosen: nothing to crawl, not "every forum".
        assertEquals("", IndexingWorker.parseForumIds("r11"))
        assertEquals(setOf("574", "r11"), IndexingWorker.selectedForumSet(" 574, r11 ,"))
        assertEquals(emptySet<String>(), IndexingWorker.selectedForumSet(""))
    }

    @Test
    fun `parseForumIds falls back when value is blank`() {
        val parsed = IndexingWorker.parseForumIds(" , , ")

        assertEquals(RutrackerApi.AUDIOBOOKS_FORUM_IDS, parsed)
    }

    @Test
    fun `resolveForumIds uses persisted selection for periodic work`() {
        val forumIds =
            IndexingWorker.resolveForumIds(
                inputForumIds = "400",
                selectedForumIds = "574,1036",
                useSelectedForumIds = true,
            )

        assertEquals("574,1036", forumIds)
    }

    @Test
    fun `resolveDaysWindow prefers explicit input over settings`() {
        val days =
            IndexingWorker.resolveDaysWindow(
                inputDaysWindow = 14,
                settingsDaysWindow = 7,
            )

        assertEquals(14, days)
    }

    @Test
    fun `resolveDaysWindow falls back to persisted setting when input absent`() {
        val days =
            IndexingWorker.resolveDaysWindow(
                inputDaysWindow = IndexingWorkerInputDataTest.DAYS_WINDOW_ABSENT,
                settingsDaysWindow = 7,
            )

        assertEquals(7, days)
    }

    @Test
    fun `resolveDaysWindow never returns negative`() {
        val days =
            IndexingWorker.resolveDaysWindow(
                inputDaysWindow = IndexingWorkerInputDataTest.DAYS_WINDOW_ABSENT,
                settingsDaysWindow = -5,
            )

        assertEquals(0, days)
    }

    private companion object {
        const val DAYS_WINDOW_ABSENT = -1
    }
}
