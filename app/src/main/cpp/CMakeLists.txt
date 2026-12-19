cmake_minimum_required(VERSION 3.24)
project(fuyao-keyboard VERSION ${VERSION_NAME} LANGUAGES CXX)

set(PREBUILT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt")
set(RIME_DIR "${PREBUILT_DIR}/librime/${ANDROID_ABI}")

# Keep the statically registered Lua, prediction, octagram and levers modules.
add_library(librime STATIC IMPORTED)
set_target_properties(librime PROPERTIES
        IMPORTED_LOCATION "${RIME_DIR}/lib/librime.a"
        INTERFACE_INCLUDE_DIRECTORIES "${RIME_DIR}/include"
        )

add_library(fuyao-rime SHARED
        stderrlog.cpp
        rimejni/rime_jni.cpp
        rimejni/rime_engine.cpp
        rimejni/rime_input.cpp
        )
target_compile_features(fuyao-rime PRIVATE cxx_std_17)
target_compile_definitions(fuyao-rime PRIVATE FUYAO_VERSION="${VERSION_NAME}")
target_link_options(fuyao-rime PRIVATE "LINKER:--hash-style=gnu,--build-id=none,--exclude-libs,ALL")
target_link_libraries(fuyao-rime PRIVATE
        $<LINK_LIBRARY:WHOLE_ARCHIVE,librime>
        "${PREBUILT_DIR}/glog/${ANDROID_ABI}/lib/libglog.a"
        "${PREBUILT_DIR}/leveldb/${ANDROID_ABI}/lib/libleveldb.a"
        "${PREBUILT_DIR}/lua/${ANDROID_ABI}/lib/liblua_static.a"
        "${PREBUILT_DIR}/marisa/${ANDROID_ABI}/lib/libmarisa.a"
        "${PREBUILT_DIR}/opencc/${ANDROID_ABI}/lib/libopencc.a"
        "${PREBUILT_DIR}/yaml-cpp/${ANDROID_ABI}/lib/libyaml-cpp.a"
        log icu
        )

# Stable C API v20 (microsoft/onnxruntime v1.20.1, MIT). Reuse the packaged runtime.
add_library(fuyao-text SHARED text/text_model.cpp)
target_compile_features(fuyao-text PRIVATE cxx_std_17)
target_link_libraries(fuyao-text PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libonnxruntime.so")
