cmake_minimum_required(VERSION 3.22.1)
project(shortspeech LANGUAGES C CXX)
include(FetchContent)

set(CMAKE_CXX_STANDARD 17)
# The speech engine must be optimised in every build type.
add_compile_options(-O3)
add_compile_definitions(NDEBUG)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
if(ANDROID)
 set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
 # Fast int8 kernels (Galaxy S23 Ultra class CPUs). Speech.supported() checks the phone first.
 set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod+i8mm" CACHE STRING "" FORCE)
endif()

# whisper.cpp v1.9.5: Whisper and NVIDIA Parakeet in one library.
FetchContent_Declare(whisper GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git GIT_TAG d1be6fde11ac6e0407606b4e42fe72d34add8037)
FetchContent_GetProperties(whisper)
if(NOT whisper_POPULATED)
 FetchContent_Populate(whisper)
endif()
if(ANDROID)
 # ggml probes the compiler's features without the cross-compile target; add it.
 set(cpu_file "${whisper_SOURCE_DIR}/ggml/src/ggml-cpu/CMakeLists.txt")
 file(READ "${cpu_file}" cpu_cmake)
 string(REPLACE "COMMAND \${CMAKE_C_COMPILER} \${ARCH_FLAGS} -dM -E -" "COMMAND \${CMAKE_C_COMPILER} --target=\${CMAKE_C_COMPILER_TARGET} \${ARCH_FLAGS} -dM -E -" cpu_cmake "${cpu_cmake}")
 file(WRITE "${cpu_file}" "${cpu_cmake}")
endif()
add_subdirectory("${whisper_SOURCE_DIR}" "${whisper_BINARY_DIR}" EXCLUDE_FROM_ALL)

if(ANDROID)
 add_library(shortspeech SHARED speech_jni.cpp)
 target_link_libraries(shortspeech PRIVATE whisper parakeet log)
 target_link_options(shortspeech PRIVATE "-Wl,-z,max-page-size=16384")
else()
 # Desktop check of the same code: speech-check MODEL AUDIO.f32 LANGUAGE
 add_executable(speech-check speech_check.cpp)
 target_link_libraries(speech-check PRIVATE whisper parakeet)
endif()
