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

// JNI bridge for RnnoiseNative (Kotlin). One DenoiseState per audio channel; frames are 480 samples at 48 kHz
// in 16-bit scale (+-32768), processed in place.

#include <jni.h>
#include <stdint.h>
#include "rnnoise.h"

#define JNI_FN(name) Java_com_jabook_app_jabook_audio_processors_RnnoiseNative_##name

JNIEXPORT jlong JNICALL JNI_FN(nativeCreate)(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jlong) (intptr_t) rnnoise_create(NULL);
}

JNIEXPORT void JNICALL JNI_FN(nativeDestroy)(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    if (handle != 0) rnnoise_destroy((DenoiseState *) (intptr_t) handle);
}

JNIEXPORT jint JNICALL JNI_FN(nativeFrameSize)(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return rnnoise_get_frame_size();
}

// Denoises one frame of `frame` in place; returns the voice probability (0..1), or -1 on bad input.
JNIEXPORT jfloat JNICALL JNI_FN(nativeProcessFrame)(JNIEnv *env, jclass clazz, jlong handle, jfloatArray frame) {
    (void) clazz;
    if (handle == 0 || frame == NULL) return -1.0f;
    if ((*env)->GetArrayLength(env, frame) < rnnoise_get_frame_size()) return -1.0f;
    // Critical: no copy on the audio thread; nothing in between calls back into the VM.
    float *samples = (float *) (*env)->GetPrimitiveArrayCritical(env, frame, NULL);
    if (samples == NULL) return -1.0f;
    float vad = rnnoise_process_frame((DenoiseState *) (intptr_t) handle, samples, samples);
    (*env)->ReleasePrimitiveArrayCritical(env, frame, samples, 0);
    return vad;
}
