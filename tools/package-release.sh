#!/usr/bin/env bash
# Builds and audits Nearo release artifacts (APK for sideload, AAB for Play Store).
# Usage: tools/package-release.sh
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [ -z "${JAVA_HOME:-}" ] && ! command -v java >/dev/null 2>&1; then
  for candidate in /snap/android-studio/current/jbr /usr/lib/jvm/java-25-openjdk-amd64 /usr/lib/jvm/temurin-25-jdk-amd64; do
    if [ -x "$candidate/bin/java" ]; then
      export JAVA_HOME="$candidate"
      break
    fi
  done
fi

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
AAPT2="$(ls -d "$SDK"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n1 || true)"
if [ -z "${AAPT2}" ] || [ ! -x "${AAPT2}" ]; then
  echo "aapt2 not found under $SDK/build-tools. Set ANDROID_HOME." >&2
  exit 2
fi

./gradlew testDebugUnitTest compileDebugAndroidTestJavaWithJavac lint assembleRelease bundleRelease

SIGNED_APK="app/build/outputs/apk/release/app-release.apk"
UNSIGNED_APK="app/build/outputs/apk/release/app-release-unsigned.apk"
RELEASE_AAB="app/build/outputs/bundle/release/app-release.aab"

if [ -f "$SIGNED_APK" ]; then
  APK="$SIGNED_APK"
  SIGN_STATUS="signed"
elif [ -f "$UNSIGNED_APK" ]; then
  APK="$UNSIGNED_APK"
  SIGN_STATUS="unsigned (create keystore.properties to sign for Phase 8 / v1.0.0)"
else
  echo "FAIL: no release APK produced under app/build/outputs/apk/release/." >&2
  exit 1
fi

if [ ! -f "$RELEASE_AAB" ]; then
  echo "FAIL: Play Store bundle missing at $RELEASE_AAB." >&2
  exit 1
fi

./tools/audit-manifest.sh "$APK"
./tools/check-logging.sh

if "$AAPT2" dump badging "$APK" | grep -q "application-debuggable"; then
  echo "FAIL: release APK must not be debuggable." >&2
  exit 1
fi

if "$AAPT2" dump xmltree "$APK" --file AndroidManifest.xml | grep -q "allowBackup.*=true"; then
  echo "FAIL: release APK must keep allowBackup=false." >&2
  exit 1
fi

echo "PASS: Release packaging checks succeeded ($SIGN_STATUS)."
echo "  APK: $APK"
echo "  AAB: $RELEASE_AAB"
