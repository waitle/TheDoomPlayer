cmake_minimum_required(VERSION 3.22.1)

# llama.cpp(GGUF) 추론을 JNI 로 감싼 라이브러리. 앱(안드로이드)과 PC 실험실(:llmlab)이 같은 소스를 쓴다.
project(magicllama LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# API 가 자주 바뀌므로 확인한 태그에 묶는다. 올릴 때는 magic_llama.cpp 가 쓰는 함수(llama_process, common_chat_session 등)를 다시 본다.
set(LLAMA_TAG "b12255")

# 받아 둔 소스가 있으면 그것을 쓰고(-DLLAMA_DIR 또는 .lab/llama.cpp), 없으면 태그를 받아 온다.
if(NOT LLAMA_DIR AND EXISTS "${CMAKE_CURRENT_LIST_DIR}/../.lab/llama.cpp/CMakeLists.txt")
    set(LLAMA_DIR "${CMAKE_CURRENT_LIST_DIR}/../.lab/llama.cpp")
endif()

set(LLAMA_BUILD_COMMON   ON  CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP      OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL        OFF CACHE BOOL "" FORCE)
set(LLAMA_ALL_WARNINGS   OFF CACHE BOOL "" FORCE)
# libomp.so 를 따로 싣지 않으려고 ggml 의 자체 스레드 풀을 쓴다.
set(GGML_OPENMP          OFF CACHE BOOL "" FORCE)

if(ANDROID)
    # 기기마다 CPU 명령어(dotprod, i8mm, SVE)가 달라서 변형을 모두 만들어 두고 실행할 때 맞는 것을 올린다.
    set(BUILD_SHARED_LIBS     ON  CACHE BOOL "" FORCE)
    set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
    set(GGML_BACKEND_DL       ON  CACHE BOOL "" FORCE)
    set(GGML_CPU_ALL_VARIANTS ON  CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE        OFF CACHE BOOL "" FORCE)
else()
    # PC 실험실은 DLL 하나로 끝나게 정적으로 묶는다.
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    # C++ 런타임도 안에 넣는다. JDK 가 제 폴더의 오래된 msvcp140.dll 을 먼저 올려서, 새 컴파일러로 만든 std::mutex 가 죽는다.
    set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
endif()

# 안드로이드는 전부 빌드한다. CPU 변형은 아무도 링크하지 않는 모듈이라, 빼 두면 Gradle 이 APK 에 싣지 않는다.
if(ANDROID)
    set(LLAMA_SUBDIR_MODE "")
else()
    set(LLAMA_SUBDIR_MODE EXCLUDE_FROM_ALL)
endif()

if(LLAMA_DIR)
    message(STATUS "llama.cpp: ${LLAMA_DIR}")
    add_subdirectory("${LLAMA_DIR}" llama-build ${LLAMA_SUBDIR_MODE})
else()
    include(FetchContent)
    message(STATUS "llama.cpp: fetching ${LLAMA_TAG}")
    # 태그의 소스 묶음을 받는다. CMake 3.22 의 얕은 git clone 은 가지 끝만 받아서, master 가 태그를 지나가면 태그를 찾지 못한다.
    FetchContent_Declare(llama_cpp
        URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/${LLAMA_TAG}.tar.gz)
    FetchContent_GetProperties(llama_cpp)
    if(NOT llama_cpp_POPULATED)
        FetchContent_Populate(llama_cpp)
    endif()
    set(LLAMA_DIR "${llama_cpp_SOURCE_DIR}")
    add_subdirectory("${LLAMA_DIR}" llama-build ${LLAMA_SUBDIR_MODE})
endif()

add_library(magicllama SHARED magic_llama.cpp)

# MSVC 는 BOM 없는 소스를 시스템 코드 페이지로 읽어, 한글 주석의 끝 바이트가 줄바꿈을 삼킨다.
if(MSVC)
    target_compile_options(magicllama PRIVATE /utf-8)
endif()

target_include_directories(magicllama PRIVATE
    "${LLAMA_DIR}/include"
    "${LLAMA_DIR}/common"
    "${LLAMA_DIR}/ggml/include"
    "${LLAMA_DIR}/vendor")

if(ANDROID)
    target_link_libraries(magicllama PRIVATE llama-common llama android log)
else()
    find_package(JNI REQUIRED)
    target_include_directories(magicllama PRIVATE ${JNI_INCLUDE_DIRS})
    target_link_libraries(magicllama PRIVATE llama-common llama)
endif()
