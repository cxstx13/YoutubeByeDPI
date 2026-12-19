#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?set Android SDK root}" "${ANDROID_NDK_HOME:?set Android NDK root (r26d)}"
export TOOLS="$PWD/tools" ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar" D8="$PWD/tools/d8"
mkdir -p tools work
fetch(){
 if [ ! -s "tools/$1" ]; then curl --proto '=https' --fail -LsS --retry 2 "$3" -o "tools/$1"; fi
 printf '%s  %s\n' "$2" "tools/$1" | sha256sum -c -
}
fetch rlx.jar bba68fd574e1e23b981f0416347b005173aa19a276448e3497c24da3fbc57259 https://github.com/Ramik4/rlx-patches/releases/download/v2.6.0/rlx-patches-2.6.0.mpp
fetch desktop.jar 7d6a28a58bd772f80646f6c4aa3bf5fae7836ded0702705750a5bd5d6144b583 https://github.com/MorpheApp/morphe-desktop/releases/download/v2.7.0/morphe-desktop-2.7.0-all.jar
fetch r8.jar 1067d4bb884a065f7a73119e8adbfecfe260d5c53018a4cb4f2592061cbf62a2 https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.6.1/r8-9.6.1.jar
fetch kot.zip c8d546f9ff433b529fb0ad43feceb39831040cae2ca8d17e7df46364368c9a9e https://github.com/JetBrains/kotlin/releases/download/v2.3.10/kotlin-compiler-2.3.10.zip
unzip -qo tools/kot.zip -d tools
printf '#!/bin/bash\nexec java -cp "$TOOLS/r8.jar" com.android.tools.r8.D8 "$@"\n' > tools/d8
chmod +x tools/d8 tools/kotlinc/bin/kotlinc
for abi in arm64-v8a armeabi-v7a; do
  cmake -S native/src/main/cpp -B "work/$abi" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-24 -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5
  cmake --build "work/$abi" -j2
done
bash compile-rlx.sh
bash smoke.sh
