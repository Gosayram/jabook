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

// RNNoise 0.2's vec.h / vec_neon.h include Opus' os_support.h, which the release does not ship (x86 builds take
// the AVX path and never include it). Only OPUS_CLEAR is needed; it maps to RNNoise's own RNN_CLEAR.
#ifndef JABOOK_RNNOISE_OS_SUPPORT_H
#define JABOOK_RNNOISE_OS_SUPPORT_H

#include "common.h"

#ifndef OPUS_CLEAR
#define OPUS_CLEAR(dst, n) RNN_CLEAR(dst, n)
#endif

#endif
