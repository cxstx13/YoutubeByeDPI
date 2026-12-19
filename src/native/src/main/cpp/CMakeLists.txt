cmake_minimum_required(VERSION 3.22.1)
project(byedpi_hook C CXX ASM)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_C_STANDARD 11)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(FetchContent)

set(GH_BASE "https://github.")
string(APPEND GH_BASE "com/")

# 1. Скачиваем исходники ShadowHook
FetchContent_Declare(
    shadowhook
    GIT_REPOSITORY "${GH_BASE}bytedance/android-inline-hook.git"
    GIT_TAG        v1.0.10
    GIT_SHALLOW    TRUE
)
FetchContent_GetProperties(shadowhook)
if(NOT shadowhook_POPULATED)
    FetchContent_Populate(shadowhook)
endif()

set(SH_CPP "${shadowhook_SOURCE_DIR}/shadowhook/src/main/cpp")
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(SH_ARCH arm64)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    set(SH_ARCH arm)
else()
    message(FATAL_ERROR "Unsupported ABI ${ANDROID_ABI}")
endif()
file(GLOB SHADOWHOOK_SRC
    "${SH_CPP}/*.c"
    "${SH_CPP}/arch/${SH_ARCH}/*.c"
    "${SH_CPP}/arch/${SH_ARCH}/*.S"
    "${SH_CPP}/common/*.c"
    "${SH_CPP}/third_party/xdl/*.c"
)

add_library(shadowhook_lib STATIC ${SHADOWHOOK_SRC})
target_include_directories(shadowhook_lib PUBLIC
    "${SH_CPP}/include"
    "${SH_CPP}"
    "${SH_CPP}/common"
    "${SH_CPP}/arch/${SH_ARCH}"
    "${SH_CPP}/third_party/xdl"
    "${SH_CPP}/third_party/bsd"
    "${SH_CPP}/third_party/lss"
)

# 2. Скачиваем исходники ByeDPI и исключаем Windows-файлы
FetchContent_Declare(
    byedpi
    GIT_REPOSITORY "${GH_BASE}hufrea/byedpi.git"
    GIT_TAG        97bdf6b4735ae0d004bed76aee4af0372cd55ab7
    GIT_SHALLOW    FALSE
)
FetchContent_GetProperties(byedpi)
if(NOT byedpi_POPULATED)
    FetchContent_Populate(byedpi)
endif()

file(GLOB BYEDPI_SRC "${byedpi_SOURCE_DIR}/*.c")
list(FILTER BYEDPI_SRC EXCLUDE REGEX ".*win_.*\\.c$")

add_library(byedpi_lib STATIC ${BYEDPI_SRC})
target_include_directories(byedpi_lib PUBLIC "${byedpi_SOURCE_DIR}")

# 3. Собираем финальную библиотеку libbyedpi_hook.so
add_library(${CMAKE_PROJECT_NAME} SHARED
    native-hook.cpp
    byedpi_runner.c
    local_connect.c
)

target_link_libraries(${CMAKE_PROJECT_NAME}
    android
    log
    dl
    shadowhook_lib
    byedpi_lib
)

target_link_options(${CMAKE_PROJECT_NAME} PRIVATE -Wl,--wrap=connect_hook -Wl,--wrap=exit -Wl,--wrap=loop_event -Wl,-z,max-page-size=16384)

