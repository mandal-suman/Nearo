#!/usr/bin/env bash
# Builds and audits both Nearo edition artifacts (bleOnly & connected APKs and AABs).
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

./gradlew \
  testBleOnlyDebugUnitTest \
  testConnectedDebugUnitTest \
  compileBleOnlyDebugAndroidTestJavaWithJavac \
  compileConnectedDebugAndroidTestJavaWithJavac \
  lintBleOnlyDebug \
  lintConnectedDebug \
  assembleBleOnlyRelease \
  bundleBleOnlyRelease \
  assembleConnectedRelease \
  bundleConnectedRelease

audit_edition() {
  local flavor="$1"
  local bundle_dir="$2"
  local signed_apk="app/build/outputs/apk/${flavor}/release/app-${flavor}-release.apk"
  local unsigned_apk="app/build/outputs/apk/${flavor}/release/app-${flavor}-release-unsigned.apk"
  local release_aab="app/build/outputs/bundle/${bundle_dir}/app-${flavor}-release.aab"

  local apk sign_status
  if [ -f "$signed_apk" ]; then
    apk="$signed_apk"
    sign_status="signed"
  elif [ -f "$unsigned_apk" ]; then
    apk="$unsigned_apk"
    sign_status="unsigned"
  else
    echo "FAIL [$flavor]: no release APK produced." >&2
    exit 1
  fi

  if [ ! -f "$release_aab" ]; then
    echo "FAIL [$flavor]: Play Store bundle missing at $release_aab." >&2
    exit 1
  fi

  ./tools/audit-manifest.sh --profile "$flavor" "$apk"

  if "$AAPT2" dump badging "$apk" | grep -q "application-debuggable"; then
    echo "FAIL [$flavor]: release APK must not be debuggable." >&2
    exit 1
  fi

  if "$AAPT2" dump xmltree "$apk" --file AndroidManifest.xml | grep -q "allowBackup.*=true"; then
    echo "FAIL [$flavor]: release APK must keep allowBackup=false." >&2
    exit 1
  fi

  echo "PASS [$flavor]: $apk ($sign_status) & $release_aab"
}

audit_edition "bleOnly" "bleOnlyRelease"
audit_edition "connected" "connectedRelease"
./tools/check-logging.sh
echo "PASS: Release packaging checks succeeded for both editions."
