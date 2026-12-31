# OneMusic's native code.

cmake_minimum_required(VERSION 3.22.1)
project(onemusic_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# A library of ours: nothing but JNI_OnLoad is visible, and its segments sit on 16 KB, which phones with pages of that size need and
# others take as well.
function(onemusic_library name)
    add_library(${name} SHARED ${ARGN})
    target_compile_options(${name} PRIVATE -fvisibility=hidden)
    target_link_options(${name} PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,--gc-sections"
        "-Wl,--version-script,${CMAKE_CURRENT_SOURCE_DIR}/exports.map")
    set_property(TARGET ${name} APPEND PROPERTY LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/exports.map")
endfunction()

# DSD files (DSF, DFF): the decimator makes ordinary sound of the 1-bit stream. No fast-math: its filter sums are exact on purpose.
onemusic_library(onemusic_dsd dsd/dsd_decimator.cpp)
target_compile_options(onemusic_dsd PRIVATE -O3 -fno-fast-math -ffp-contract=off)

# DST, the lossless compression inside some DFF files. LGPL-2.1 (dsd/dst/NOTICE.md), so a library of its own that can be rebuilt or
# replaced without the rest.
onemusic_library(onemusic_dst dsd/dst/decoder.c dsd/dst/jni.cpp)
target_compile_options(onemusic_dst PRIVATE -O3 -fno-strict-aliasing)

# The exact output to a DAC (direct/). Two ways: an AAudio exclusive stream through Oboe (Apache-2.0), whose own conversions are compiled
# out, since a stream that needed one is one we refuse; and a USB audio driver of our own on libusb (LGPL-2.1), for any DAC on any Android.
find_library(log-lib log)
include(FetchContent)
set(OBOE_DISABLE_CONVERSION ON CACHE BOOL "" FORCE)
FetchContent_Declare(oboe
    URL https://github.com/google/oboe/archive/refs/tags/1.11.0.tar.gz
    URL_HASH SHA256=0ccf2110640a2b4489f1c93a404f2978656b434d8c5dc9cb6258f9cc95c79b15)
FetchContent_MakeAvailable(oboe)
onemusic_library(onemusic_exclusive direct/exclusive_output.cpp)
target_compile_options(onemusic_exclusive PRIVATE -O2 -Wall -Wextra)
target_link_libraries(onemusic_exclusive PRIVATE oboe ${log-lib})

# libusb's release has no CMake build: its own list of sources for Android (android/jni/libusb.mk) and its config.h.
FetchContent_Declare(libusb
    URL https://github.com/libusb/libusb/releases/download/v1.0.27/libusb-1.0.27.tar.bz2
    URL_HASH SHA256=ffaa41d741a8a3bee244ac8e54a72ea05bf2879663c098c82fc5757853441575)
FetchContent_MakeAvailable(libusb)
add_library(onemusic_libusb STATIC
    ${libusb_SOURCE_DIR}/libusb/core.c
    ${libusb_SOURCE_DIR}/libusb/descriptor.c
    ${libusb_SOURCE_DIR}/libusb/hotplug.c
    ${libusb_SOURCE_DIR}/libusb/io.c
    ${libusb_SOURCE_DIR}/libusb/sync.c
    ${libusb_SOURCE_DIR}/libusb/strerror.c
    ${libusb_SOURCE_DIR}/libusb/os/linux_usbfs.c
    ${libusb_SOURCE_DIR}/libusb/os/events_posix.c
    ${libusb_SOURCE_DIR}/libusb/os/threads_posix.c
    ${libusb_SOURCE_DIR}/libusb/os/linux_netlink.c)
target_include_directories(onemusic_libusb
    PRIVATE ${libusb_SOURCE_DIR}/android ${libusb_SOURCE_DIR}/libusb/os
    PUBLIC ${libusb_SOURCE_DIR}/libusb)
target_compile_options(onemusic_libusb PRIVATE -O2 -fvisibility=hidden -pthread -w)
set_target_properties(onemusic_libusb PROPERTIES POSITION_INDEPENDENT_CODE ON)
onemusic_library(onemusic_usb direct/usb_transport.cpp)
target_compile_options(onemusic_usb PRIVATE -O2 -Wall -Wextra)
target_link_libraries(onemusic_usb PRIVATE onemusic_libusb ${log-lib})
