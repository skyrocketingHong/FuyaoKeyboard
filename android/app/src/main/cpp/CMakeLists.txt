cmake_minimum_required(VERSION 3.24)
# CMake accepts only the numeric core. JNI receives the complete SemVer below.
string(REGEX MATCH "^[0-9]+[.][0-9]+[.][0-9]+" VERSION_CORE "${VERSION_NAME}")
project(fuyao-keyboard VERSION ${VERSION_CORE} LANGUAGES C CXX)

set(PREBUILT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt")
set(RIME_DIR "${PREBUILT_DIR}/librime/${ANDROID_ABI}")

# Keep the statically registered Lua, prediction, octagram and levers modules.
add_library(librime STATIC IMPORTED)
set_target_properties(librime PROPERTIES
        IMPORTED_LOCATION "${RIME_DIR}/lib/librime.a"
        INTERFACE_INCLUDE_DIRECTORIES "${RIME_DIR}/include"
        )

set(CONVERSION_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../apple/Sources/CConversion")
add_library(fuyao-conversion SHARED "${CONVERSION_DIR}/Conversion.c" conversion.cpp)
target_include_directories(fuyao-conversion PRIVATE "${CONVERSION_DIR}/include")
target_compile_features(fuyao-conversion PRIVATE cxx_std_17)
target_link_options(fuyao-conversion PRIVATE "LINKER:--hash-style=gnu,--build-id=none,--exclude-libs,ALL")
target_link_libraries(fuyao-conversion PRIVATE
        "${PREBUILT_DIR}/lua/${ANDROID_ABI}/lib/liblua_static.a"
        "${PREBUILT_DIR}/opencc/${ANDROID_ABI}/lib/libopencc.a"
        "${PREBUILT_DIR}/marisa/${ANDROID_ABI}/lib/libmarisa.a"
        log icu)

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

# Use the pinned NDK's host compiler. Only a built-in SPIR-V compute kernel is
# accepted by the isolated service. Model packages supply data, not shaders.
file(GLOB shader_tools "${CMAKE_ANDROID_NDK}/shader-tools/*")
find_program(GLSLC glslc HINTS ${shader_tools} NO_DEFAULT_PATH NO_CMAKE_FIND_ROOT_PATH REQUIRED)
set(projection "${CMAKE_CURRENT_BINARY_DIR}/projection.inc")
set(transformer "${CMAKE_CURRENT_BINARY_DIR}/transformer.inc")
add_custom_command(OUTPUT "${transformer}"
        COMMAND "${GLSLC}" --target-env=vulkan1.0 -O -mfmt=c "${CMAKE_CURRENT_SOURCE_DIR}/text/transformer.comp" -o "${transformer}"
        DEPENDS text/transformer.comp VERBATIM)
add_custom_command(OUTPUT "${projection}"
        COMMAND "${GLSLC}" --target-env=vulkan1.0 -O -mfmt=c "${CMAKE_CURRENT_SOURCE_DIR}/text/projection.comp" -o "${projection}"
        DEPENDS text/projection.comp VERBATIM)

# Stable C API v20 (microsoft/onnxruntime v1.20.1, MIT). Reuse the packaged runtime.
add_library(fuyao-text SHARED text/text_model.cpp text/projection_client.cpp)
target_compile_features(fuyao-text PRIVATE cxx_std_17)
target_link_libraries(fuyao-text PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libonnxruntime.so")

# The driver worker accepts only bounded matrix operations. Keep the ONNX
# parser and all file descriptors for imported models in :text_inference.
add_library(fuyao-projection SHARED text/projection_host.cpp text/vulkan.cpp
        text/nnapi.cpp text/qnn.cpp "${projection}" "${transformer}")
target_compile_features(fuyao-projection PRIVATE cxx_std_17)
target_include_directories(fuyao-projection PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
target_link_libraries(fuyao-projection PRIVATE vulkan neuralnetworks dl)
if(FUYAO_QNN_HTP AND ANDROID_ABI STREQUAL "arm64-v8a")
    target_sources(fuyao-projection PRIVATE text/htp_graph.cpp)
    target_compile_definitions(fuyao-projection PRIVATE FUYAO_QNN_HTP)
    target_include_directories(fuyao-projection PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../../voice-pack/include/QNN")
endif()
