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

package com.jabook.app.jabook.audio.processors

/**
 * The playing book's loudness gain, read by every [LoudnessNormalizer] (one per player, rebuilt when audio settings
 * change). Process-wide so a rebuilt chain picks the current book's gain up at once.
 */
public object BookLoudnessGain {
    /** Linear gain from the book's measured loudness; null while the book is not measured (normalizer: unity). */
    @Volatile
    public var linear: Float? = null
}
