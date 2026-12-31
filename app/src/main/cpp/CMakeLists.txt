cmake_minimum_required(VERSION 3.22)
project(denoise C)

# The same ghostty commit as den, so both ends read a snapshot the same way.
# Needs zig 0.17 on the PATH, and ANDROID_HOME or ANDROID_NDK_HOME set.
include(FetchContent)
FetchContent_Declare(ghostty
    URL https://github.com/ghostty-org/ghostty/archive/0fa3d577a5614150ff8e2c152de5fb9d5c6d2dec.tar.gz
    EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(ghostty)

# aro is a lazy dependency there. Because of a bug, Zig 0.17 then gets it from Codeberg instead of
# from ghostty's mirror, and crashes with "General protection exception" when Codeberg is down.
# ghostty fixed this in d5f983e. Once den and denoise use a commit that has it, remove this.
file(READ ${ghostty_SOURCE_DIR}/build.zig.zon zon)
string(REGEX REPLACE "(\\.hash = \"aro-[^\"]*\",)[ \r\n]*\\.lazy = true," "\\1" eager "${zon}")
if(NOT eager STREQUAL zon)
    file(WRITE ${ghostty_SOURCE_DIR}/build.zig.zon "${eager}")
endif()

# With no version given, ghostty looks for one in git. It finds denoise's release tags, and stops.
ghostty_vt_add_target(NAME android ZIG_TARGET aarch64-linux-android.${ANDROID_PLATFORM_LEVEL}
    ZIG_FLAGS -Dversion-string=0.0.0)

add_library(denoise SHARED vt.c)
target_compile_options(denoise PRIVATE -Wall -Wextra -Werror)
target_link_libraries(denoise PRIVATE ghostty-vt-static-android jnigraphics)
