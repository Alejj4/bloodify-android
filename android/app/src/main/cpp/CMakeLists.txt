cmake_minimum_required(VERSION 3.22.1)
project("bloodify_jni" LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(bloodify_core SHARED IMPORTED)
set_target_properties(bloodify_core PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libbloodify_core.so"
)

add_library(bloodify_jni SHARED
    audio_engine.cpp
    vis_gl.cpp
    jni_bridge.cpp
)

target_include_directories(bloodify_jni PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")

target_link_libraries(bloodify_jni
    bloodify_core
    aaudio
    GLESv3
    EGL
    android
    log
    m
)
