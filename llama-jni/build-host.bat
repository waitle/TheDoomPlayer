@echo off
rem Builds magicllama.dll for the PC lab (:llmlab). Needs the Visual Studio 2022 C++ build tools and a JDK.
rem Output: llama-jni\build\host\magicllama.dll
setlocal
set "VSROOT=%ProgramFiles(x86)%\Microsoft Visual Studio\2022\BuildTools"
if not exist "%VSROOT%\VC\Auxiliary\Build\vcvars64.bat" set "VSROOT=%ProgramFiles%\Microsoft Visual Studio\2022\Community"
if not exist "%VSROOT%\VC\Auxiliary\Build\vcvars64.bat" (
    echo Visual Studio 2022 C++ build tools not found.
    exit /b 1
)
call "%VSROOT%\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 1
cd /d "%~dp0"
cmake -S . -B build\host -G Ninja -DCMAKE_BUILD_TYPE=Release || exit /b 1
cmake --build build\host --target magicllama || exit /b 1
echo built %~dp0build\host\magicllama.dll
