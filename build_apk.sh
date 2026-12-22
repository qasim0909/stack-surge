#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK_DIR="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="${SDK_DIR}/build-tools/35.0.0"
PLATFORM_JAR="${SDK_DIR}/platforms/android-35/android.jar"

SRC_DIR="${ROOT_DIR}/app/src/main/java"
RES_DIR="${ROOT_DIR}/app/src/main/res"
MANIFEST="${ROOT_DIR}/app/src/main/AndroidManifest.xml"
BUILD_DIR="${ROOT_DIR}/build"
DIST_DIR="${ROOT_DIR}/dist"
KEYSTORE="${ROOT_DIR}/keystore/release.jks"
APK_NAME="StackSurge-v1.0.0.apk"

echo "==> Cleaning build directory..."
rm -rf "${BUILD_DIR}" "${DIST_DIR}"
mkdir -p "${BUILD_DIR}/res_compiled" "${BUILD_DIR}/gen" "${BUILD_DIR}/classes" "${BUILD_DIR}/dex" "${DIST_DIR}" "$(dirname "${KEYSTORE}")"

echo "==> Running GameEngine JVM unit tests..."
mkdir -p "${BUILD_DIR}/test-classes"
javac --release 11 -d "${BUILD_DIR}/test-classes" \
  "${SRC_DIR}/com/stacksurge/game/GameEngine.java" \
  "${ROOT_DIR}/app/src/test/java/com/stacksurge/game/GameEngineTest.java"
java -cp "${BUILD_DIR}/test-classes" com.stacksurge.game.GameEngineTest

echo "==> Compiling Android resources with aapt2..."
"${BUILD_TOOLS}/aapt2" compile --dir "${RES_DIR}" -o "${BUILD_DIR}/res_compiled/resources.zip"

echo "==> Linking resources and generating R.java..."
"${BUILD_TOOLS}/aapt2" link \
  -o "${BUILD_DIR}/unaligned.apk" \
  -I "${PLATFORM_JAR}" \
  --manifest "${MANIFEST}" \
  --java "${BUILD_DIR}/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 35 \
  --version-code 1 \
  --version-name "1.0.0" \
  "${BUILD_DIR}/res_compiled/resources.zip"

echo "==> Compiling Java sources for Android (bytecode 11)..."
JAVA_FILES=$(find "${SRC_DIR}" "${BUILD_DIR}/gen" -name "*.java")
javac --release 11 \
  -classpath "${PLATFORM_JAR}" \
  -d "${BUILD_DIR}/classes" \
  ${JAVA_FILES}

echo "==> Converting bytecode to DEX with d8..."
CLASS_FILES=$(find "${BUILD_DIR}/classes" -name "*.class")
"${BUILD_TOOLS}/d8" \
  --release \
  --min-api 24 \
  --lib "${PLATFORM_JAR}" \
  --output "${BUILD_DIR}/dex" \
  ${CLASS_FILES}

echo "==> Adding classes.dex to APK..."
(cd "${BUILD_DIR}/dex" && zip -q -u "${BUILD_DIR}/unaligned.apk" classes.dex)

echo "==> Aligning APK with zipalign..."
"${BUILD_TOOLS}/zipalign" -f -p 4 "${BUILD_DIR}/unaligned.apk" "${BUILD_DIR}/aligned.apk"

if [[ ! -f "${KEYSTORE}" ]]; then
  echo "==> Generating release signing keystore..."
  keytool -genkeypair -v \
    -keystore "${KEYSTORE}" \
    -storepass stacksurge2026 \
    -keypass stacksurge2026 \
    -alias stacksurge \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Stack Surge, OU=Game Studio, O=StackSurge, L=Karachi, ST=Sindh, C=PK" >/dev/null 2>&1
fi

echo "==> Signing APK (v1 + v2 + v3) with apksigner..."
"${BUILD_TOOLS}/apksigner" sign \
  --ks "${KEYSTORE}" \
  --ks-key-alias stacksurge \
  --ks-pass pass:stacksurge2026 \
  --key-pass pass:stacksurge2026 \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "${DIST_DIR}/${APK_NAME}" \
  "${BUILD_DIR}/aligned.apk"

echo "==> Verifying signed APK..."
"${BUILD_TOOLS}/apksigner" verify --verbose "${DIST_DIR}/${APK_NAME}"

echo "==> Inspecting APK badging..."
"${BUILD_TOOLS}/aapt" dump badging "${DIST_DIR}/${APK_NAME}" | head -n 25

ls -lh "${DIST_DIR}/${APK_NAME}"
echo "==> Build succeeded: ${DIST_DIR}/${APK_NAME}"
