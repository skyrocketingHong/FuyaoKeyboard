cmake_minimum_required(VERSION 3.18)

project(fcitx5-android VERSION ${VERSION_NAME})

# For reproducible build
add_link_options("LINKER:--hash-style=gnu,--build-id=none")

# prefab dependency
find_package(fcitx5 REQUIRED CONFIG)
get_target_property(FCITX5_CMAKE_MODULES fcitx5::cmake INTERFACE_INCLUDE_DIRECTORIES)
set(CMAKE_MODULE_PATH ${FCITX5_CMAKE_MODULES} ${CMAKE_MODULE_PATH})

find_package(Fcitx5Core MODULE)
find_package(Fcitx5Module MODULE)

include("${FCITX_INSTALL_CMAKECONFIG_DIR}/Fcitx5Utils/Fcitx5CompilerSettings.cmake")

add_subdirectory(po)
add_subdirectory(androidfrontend)
add_subdirectory(androidkeyboard)
add_subdirectory(androidnotification)

# prebuilt libuv
set(libuv_DIR "${PREBUILT_DIR}/libuv/${ANDROID_ABI}/lib/cmake/libuv")
find_package(libuv)

# rime addon, built as part of the app (previously the standalone rime plugin)
add_subdirectory(rime)

add_library(native-lib SHARED
        native-lib.cpp
        androidaddonloader/androidaddonloader.cpp
        stderrlog.cpp
        rimejni/rime_jni.cpp
        )
# public C API of the prebuilt librime, resolved at runtime from librime.so
target_include_directories(native-lib PRIVATE "${PREBUILT_DIR}/librime/${ANDROID_ABI}/include")
target_link_libraries(native-lib
        log
        libuv::uv_a
        Fcitx5::Utils
        Fcitx5::Config
        Fcitx5::Core
        Fcitx5::Module::Clipboard
        )

# Stage the Prefab libraries explicitly so the APK includes them from spaced checkout paths.
# VERBATIM: project paths may contain spaces and parentheses
add_custom_target(copy-fcitx5-modules
        COMMAND ${CMAKE_COMMAND} -E make_directory "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
        "$<TARGET_FILE:fcitx5::Fcitx5Core>"
        "$<TARGET_FILE:fcitx5::Fcitx5Config>"
        "$<TARGET_FILE:fcitx5::Fcitx5Utils>"
        "$<TARGET_FILE:fcitx5::clipboard>"
        "$<TARGET_FILE:fcitx5::imselector>"
        "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
        COMMENT "Copying fcitx5 native libraries to :app"
        VERBATIM
        )

# install prebuilt assets
install(DIRECTORY "${PREBUILT_DIR}/opencc/data/" DESTINATION "${FCITX_INSTALL_DATADIR}/opencc" COMPONENT prebuilt-assets)
