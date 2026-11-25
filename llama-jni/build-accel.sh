#!/usr/bin/env bash
# llama.cpp 의 가속 백엔드(Adreno GPU = OpenCL, Hexagon NPU)를 만들어 app/src/main/jniLibs/arm64-v8a 에 넣는다.
#
# NPU 쪽은 Hexagon SDK 가 있어야 빌드되는데 리눅스용만 배포된다. 그래서 Qualcomm 이 올려 둔 도구 이미지를 Docker 로 쓴다.
# 앱의 Gradle 빌드는 이 스크립트 없이도 된다. 그때는 가속 백엔드가 빠지고 CPU 로만 돈다.
#
#   bash llama-jni/build-accel.sh          (Git Bash, WSL, Linux, macOS. Docker 가 켜져 있어야 한다)
#
# 결과물은 llama-jni/CMakeLists.txt 와 같은 태그·같은 옵션(공유 라이브러리, GGML_BACKEND_DL)으로 만들어야 libggml-base.so 와 맞는다.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TAG="$(sed -n 's/^set(LLAMA_TAG "\(.*\)")/\1/p' "$ROOT/llama-jni/CMakeLists.txt")"
IMAGE="ghcr.io/snapdragon-toolchain/arm64-android:v0.8"
SRC="$ROOT/.lab/llama.cpp"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"

[ -n "$TAG" ] || { echo "llama-jni/CMakeLists.txt 에서 LLAMA_TAG 를 찾지 못했습니다." >&2; exit 1; }
if [ ! -f "$SRC/CMakeLists.txt" ]; then
    git clone --depth 1 --branch "$TAG" https://github.com/ggml-org/llama.cpp "$SRC"
fi
# 태그가 다르면 구조체 배치가 달라 앱의 libggml-base.so 와 섞였을 때 메모리가 깨질 수 있다.
HAVE="$(git -C "$SRC" describe --tags --exact-match 2>/dev/null || true)"
[ "$HAVE" = "$TAG" ] || { echo "$SRC 가 $TAG 가 아닙니다(지금: ${HAVE:-알 수 없음}). 지우고 다시 실행하세요." >&2; exit 1; }

# 이 태그에 아직 없는 수정(llama-jni/patches)을 얹는다. 이미 얹혀 있으면 건너뛴다.
for PATCH in "$ROOT"/llama-jni/patches/*.patch; do
    [ -f "$PATCH" ] || continue
    if git -C "$SRC" apply --ignore-whitespace --reverse --check "$PATCH" 2>/dev/null; then continue; fi
    git -C "$SRC" apply --ignore-whitespace "$PATCH" || { echo "$PATCH 를 $SRC 에 얹지 못했습니다." >&2; exit 1; }
done

# Git Bash 가 컨테이너 안 경로를 윈도우 경로로 바꾸지 않게 한다.
export MSYS_NO_PATHCONV=1
MOUNT="$SRC"
command -v cygpath >/dev/null 2>&1 && MOUNT="$(cygpath -m "$SRC")"

docker run --rm --platform linux/amd64 -v "$MOUNT:/workspace" -w /workspace "$IMAGE" bash -c '
set -e
cmake -S . -B build-accel -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_shared \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_PREFIX_PATH=$OPENCL_SDK_ROOT \
    -DHEXAGON_SDK_ROOT=$HEXAGON_SDK_ROOT -DHEXAGON_TOOLS_ROOT=$HEXAGON_TOOLS_ROOT -DPREBUILT_LIB_DIR=android_aarch64 \
    -DBUILD_SHARED_LIBS=ON -DGGML_BACKEND_DL=ON -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF \
    -DGGML_OPENCL=ON -DGGML_HEXAGON=ON \
    -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=OFF \
    -DLLAMA_BUILD_APP=OFF -DLLAMA_OPENSSL=OFF
cmake --build build-accel --target ggml-opencl ggml-hexagon htp-v73 htp-v75 htp-v79 htp-v81 htp-v85
'

mkdir -p "$OUT"
# libggml-*.so 라는 이름이면 llama.cpp 가 시작할 때 알아서 올린다. 올릴지 말지를 앱이 정하도록 이름을 바꿔 둔다.
cp "$SRC/build-accel/bin/libggml-opencl.so"  "$OUT/libmagicaccel-opencl.so"
cp "$SRC/build-accel/bin/libggml-hexagon.so" "$OUT/libmagicaccel-hexagon.so"
# DSP 에서 도는 쪽. Hexagon 버전마다 하나씩이고, libmagicaccel-hexagon.so 가 같은 폴더에서 이 이름으로 찾는다.
cp "$SRC"/build-accel/ggml/src/ggml-hexagon/libggml-htp-v*.so "$OUT/"
ls -la "$OUT"
