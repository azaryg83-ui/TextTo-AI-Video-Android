#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="${RUNNER_TEMP:-/tmp}/videoai-wan-build"
SOURCE="$WORK/stable-diffusion.cpp"
BUILD="$WORK/build-android-vulkan"
NDK="${ANDROID_NDK_ROOT:-${ANDROID_SDK_ROOT:-$ANDROID_HOME}/ndk/27.1.12297006}"
PIN="e31a86ce9110b11a98bd5990c329093244c2d1e3"
PATCH="$ROOT/engine/wan/videoai-android.patch"
OUTPUT="$ROOT/app/src/main/jniLibs/arm64-v8a/libquartz-wan.so"

test -f "$NDK/build/cmake/android.toolchain.cmake" || { echo "Android NDK 27.1.12297006 not found: $NDK" >&2; exit 1; }
mkdir -p "$WORK"
if [ ! -d "$SOURCE/.git" ]; then
  git clone --recurse-submodules https://github.com/leejet/stable-diffusion.cpp.git "$SOURCE"
fi
git -C "$SOURCE" fetch --tags origin "$PIN"
git -C "$SOURCE" checkout --detach "$PIN"
git -C "$SOURCE" submodule update --init --recursive
ACTUAL="$(git -C "$SOURCE" rev-parse HEAD)"
test "$ACTUAL" = "$PIN" || { echo "Unexpected stable-diffusion.cpp commit: $ACTUAL" >&2; exit 1; }

# Apply the Android memory-safety patch now that the pinned upstream baseline builds.
# It enables segmented graph execution on CPU-backed parameter paths and extends
# quantized row-gather support required by the mobile Q4 model.
if git -C "$SOURCE" apply --reverse --check "$PATCH" >/dev/null 2>&1; then
  echo "Android memory-safety patch already present in restored source cache."
else
  git -C "$SOURCE" apply --check "$PATCH"
  git -C "$SOURCE" apply "$PATCH"
fi

VULKAN_HEADERS="$WORK/Vulkan-Headers"
if [ ! -d "$VULKAN_HEADERS/.git" ]; then
  git clone --depth 1 --branch v1.3.275 https://github.com/KhronosGroup/Vulkan-Headers.git "$VULKAN_HEADERS"
fi
VULKAN_HPP="$VULKAN_HEADERS/include"
SPIRV_HEADERS="$WORK/spirv-headers/include"
mkdir -p "$SPIRV_HEADERS"
cp -a /usr/include/spirv "$SPIRV_HEADERS/"
SPIRV_CMAKE="$(find /usr -name SPIRV-HeadersConfig.cmake -printf '%h\n' -quit)"
test -n "$SPIRV_CMAKE" || { echo "SPIRV-Headers CMake package not found" >&2; exit 1; }

cmake -S "$SOURCE" -B "$BUILD" \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DANDROID_STL=c++_static \
  -DCMAKE_CXX_FLAGS="-I$VULKAN_HPP -I$SPIRV_HEADERS" \
  -DSPIRV-Headers_DIR="$SPIRV_CMAKE" \
  -DGGML_OPENMP=OFF \
  -DSD_VULKAN=ON \
  -DSD_WEBP=OFF \
  -DSD_WEBM=OFF \
  -DSD_USE_SYSTEM_WEBP=ON \
  -DSD_USE_SYSTEM_WEBM=ON

cmake --build "$BUILD" --target sd-cli --parallel "${VIDEOAI_BUILD_JOBS:-2}"
mkdir -p "$(dirname "$OUTPUT")"
cp "$BUILD/bin/sd-cli" "$OUTPUT"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$OUTPUT"
chmod 0755 "$OUTPUT"
file "$OUTPUT"
readelf -h "$OUTPUT" | grep -E 'Class:|Machine:|Type:'
sha256sum "$OUTPUT"
