cmake_minimum_required(VERSION 3.22.1)
project(icar_opus LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

set(OPUS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/opus")
if(NOT EXISTS "${OPUS_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "opus not found at ${OPUS_DIR}.")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_SHARED_LIBRARY OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)

add_subdirectory("${OPUS_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/opus_build" EXCLUDE_FROM_ALL)

add_library(icar_opus SHARED
    opus_jni.cpp
)

target_include_directories(icar_opus PRIVATE
    "${OPUS_DIR}/include"
)

target_link_options(icar_opus PRIVATE
    "-Wl,-z,max-page-size=16384"
)

target_link_libraries(icar_opus PRIVATE
    opus
    log
)
