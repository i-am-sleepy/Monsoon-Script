# Native voice engine (G5, D66): transcribe.cpp (ggml) + a small JNI layer. Built only when third_party/transcribe.cpp is checked out
# (see app/build.gradle.kts); arm64-v8a only. Models are separate files the owner downloads or imports, nothing is bundled.
cmake_minimum_required(VERSION 3.22.1)
project(monsoonvoice LANGUAGES C CXX)

# E5 (D133): the lite app has no offline voice engine. Its build still runs CMake, so it gets an empty library of the same name (built in a second) that
# the app build leaves out of the APK (see app/build.gradle.kts).
if(MONSOON_LITE)
  add_library(monsoonvoice SHARED lite_empty.cpp)
  return()
endif()

set(TRANSCRIBE_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/transcribe.cpp")
set(TRANSCRIBE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_USE_SYSTEM_BLAS OFF CACHE BOOL "" FORCE)
set(TRANSCRIBE_INSTALL OFF CACHE BOOL "" FORCE)
# transcribe.cpp's include path is written relative to CMAKE_SOURCE_DIR, which is THIS project when it is added as a subdirectory:
# say where transcribe.h is for every target below (the library's own sources included).
include_directories(${TRANSCRIBE_DIR}/include)
add_subdirectory(${TRANSCRIBE_DIR} transcribe EXCLUDE_FROM_ALL)

add_library(monsoonvoice SHARED voice_jni.cpp)
target_link_libraries(monsoonvoice PRIVATE transcribe log)
target_link_options(monsoonvoice PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
