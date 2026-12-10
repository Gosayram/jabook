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

package com.jabook.app.jabook.audio

/**
 * Data class to store playback state before player recreation.
 */
public data class SavedPlaybackState(
    val currentIndex: Int,
    val currentPosition: Long,
    val isPlaying: Boolean,
)

internal object PlaybackStartPolicy {
    /**
     * Position to keep across a player recreation. A player that has not yet applied the requested
     * start of the same track still reports 0, so the requested position wins in that case.
     */
    fun positionToKeep(
        currentIndex: Int,
        currentPosition: Long,
        requestedStart: SavedPlaybackState?,
    ): Long =
        if (currentPosition <= 0L && requestedStart != null && requestedStart.currentIndex == currentIndex) {
            requestedStart.currentPosition
        } else {
            currentPosition
        }
}
