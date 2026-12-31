// How every native library of OneMusic hands its functions to Kotlin: registered from JNI_OnLoad, so that a library exports nothing else.
#pragma once
#include <jni.h>
#include <cstddef>

inline jint registerNatives(JavaVM* vm, const char* className, const JNINativeMethod* methods, std::size_t count) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass owner = env->FindClass(className);
    if (!owner) return JNI_ERR;
    const jint registered = env->RegisterNatives(owner, methods, static_cast<jint>(count));
    env->DeleteLocalRef(owner);
    return registered == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
