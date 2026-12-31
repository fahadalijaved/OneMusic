// SPDX-License-Identifier: LGPL-2.1-or-later
#include "../../register.h"
#include <array>
#include <cstdint>
#include <iterator>
#include "decoder.h"

namespace {
jlong create(JNIEnv*, jobject, jint channels) {
    dst_decoder_t* decoder = nullptr;
    if (dst_decoder_init(&decoder, channels, 2822400) != 0) return 0;
    return reinterpret_cast<jlong>(decoder);
}

jint decode(JNIEnv* env, jobject, jlong handle,
        jbyteArray input, jbyteArray output) {
    if (!handle || !input || !output) return -1;
    const int size = env->GetArrayLength(input), capacity = env->GetArrayLength(output);
    if (size < 2 || size > 1048576 || capacity < 4704 || capacity > 9408) return -1;
    jbyte* data = env->GetByteArrayElements(input, nullptr);
    if (!data) return -1;
    std::array<uint8_t, 9408> buffer{};
    int count = capacity;
    const int status = dst_decoder_decode(reinterpret_cast<dst_decoder_t*>(handle),
        reinterpret_cast<uint8_t*>(data), size, buffer.data(), &count);
    env->ReleaseByteArrayElements(input, data, JNI_ABORT);
    if (status != 0) return status;
    if (count < 0 || count > capacity) return -1;
    env->SetByteArrayRegion(output, 0, count, reinterpret_cast<jbyte*>(buffer.data()));
    return count;
}

void destroy(JNIEnv*, jobject, jlong handle) {
    dst_decoder_close(reinterpret_cast<dst_decoder_t*>(handle));
}

const JNINativeMethod kMethods[] = {
    {"create", "(I)J", reinterpret_cast<void*>(create)},
    {"decode", "(J[B[B)I", reinterpret_cast<void*>(decode)},
    {"destroy", "(J)V", reinterpret_cast<void*>(destroy)},
};
}

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
    return registerNatives(vm, "com/fahadali/onemusic/engine/dsd/DstDecoder", kMethods, std::size(kMethods));
}
