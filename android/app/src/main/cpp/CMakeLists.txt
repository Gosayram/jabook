# Copyright 2026 Jabook Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

cmake_minimum_required(VERSION 3.22.1)
project(jabook_rnnoise C)

# RNNoise 0.2 (xiph, BSD-3-Clause), vendored in rnnoise/ - see rnnoise/README.jabook.md.
add_library(jabook_rnnoise SHARED
    rnnoise_jni.c
    rnnoise/src/denoise.c
    rnnoise/src/rnn.c
    rnnoise/src/pitch.c
    rnnoise/src/kiss_fft.c
    rnnoise/src/celt_lpc.c
    rnnoise/src/nnet.c
    rnnoise/src/nnet_default.c
    rnnoise/src/parse_lpcnet_weights.c
    rnnoise/src/rnnoise_data.c
    rnnoise/src/rnnoise_tables.c
)

# rnnoise_shim/os_support.h stands in for the Opus header the v0.2 release forgot (see the file).
target_include_directories(jabook_rnnoise PRIVATE rnnoise/include rnnoise/src rnnoise_shim)
# Plain float build; NEON kernels on ARM, AVX/SSE2 on x86.
target_compile_definitions(jabook_rnnoise PRIVATE RNNOISE_BUILD)
# -Wno-#warnings: rnnoise advises AVX2 on every x86_64 file; Android's x86_64 devices are not required to have it.
target_compile_options(jabook_rnnoise PRIVATE -O2 -fvisibility=hidden -Wno-unused-function -Wno-unused-variable "-Wno-#warnings")
# 16 KB page alignment (required for Android 15+ devices with 16 KB pages).
target_link_options(jabook_rnnoise PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(jabook_rnnoise m)
