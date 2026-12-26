cmake_minimum_required(VERSION 3.22)
project(pocket_zonos LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED YES)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Link only the CPU inference core. No server, shell, media subprocess, Python,
# or graphics-driver dependency. ZAC requires Zyphra's shared convolution API
# even on CPU. Use the same upstream patch as its server CMake project.
set(RELEASE "${CMAKE_CURRENT_SOURCE_DIR}/../../vendor/zonos3")
set(RUNTIME "${RELEASE}/servers/ggml")
set(CORE "${RUNTIME}/src")
find_package(Git REQUIRED)
set(CONV_PATCH "${RUNTIME}/patches/metal-conv1d-implicit.patch")
execute_process(COMMAND "${GIT_EXECUTABLE}" -C "${RUNTIME}/ggml" apply --reverse --check "${CONV_PATCH}"
    RESULT_VARIABLE NEED_PATCH ERROR_QUIET)
if(NEED_PATCH)
    execute_process(COMMAND "${GIT_EXECUTABLE}" -C "${RUNTIME}/ggml" apply "${CONV_PATCH}"
        COMMAND_ERROR_IS_FATAL ANY)
endif()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
add_subdirectory("${RUNTIME}/ggml" ggml EXCLUDE_FROM_ALL)

set(ZONOS3_EMBED_SOURCE model/src/zonos3/registries/generation.json)
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${RELEASE}/${ZONOS3_EMBED_SOURCE}")
file(READ "${RELEASE}/${ZONOS3_EMBED_SOURCE}" generation HEX)
string(LENGTH "${generation}" n)
math(EXPR ZONOS3_EMBED_LEN "${n} / 2")
string(REGEX REPLACE "([0-9a-f][0-9a-f])" "0x\\1," ZONOS3_EMBED_BYTES "${generation}")
set(ZONOS3_EMBED_SYMBOL zonos3_generation_json)
configure_file("${CORE}/embed-json.h.in" zonos3-generation-json.h @ONLY)

add_library(zonos_core STATIC
    "${CORE}/zonos3.cpp" "${CORE}/zonos3-graph.cpp" "${CORE}/zonos3-sampler.cpp"
    "${CORE}/zonos3-prompt.cpp" "${CORE}/zonos3-generation.cpp"
    "${CORE}/zonos3-text.cpp" "${CORE}/zonos3-tokenizer.cpp"
    "${CORE}/zonos3-accent.cpp" "${CORE}/zonos3-steer.cpp"
    "${CORE}/zac.cpp" "${CORE}/spk-encoder.cpp")
target_include_directories(zonos_core PUBLIC "${CORE}" "${RUNTIME}/vendor"
    PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
target_link_libraries(zonos_core PUBLIC ggml)
if(MSVC)
    target_compile_options(zonos_core PRIVATE /utf-8 /bigobj)
endif()

add_executable(pocket_zonos worker.cpp)
target_link_libraries(pocket_zonos PRIVATE zonos_core)
if(ANDROID)
    set_target_properties(pocket_zonos PROPERTIES OUTPUT_NAME libpocket_zonos SUFFIX .so)
    target_link_options(pocket_zonos PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now -Wl,--gc-sections)
endif()
