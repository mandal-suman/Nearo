#!/usr/bin/env bash
# Fails if the APK requests any permission outside the allowed set for its edition profile
# or has an unexpected package ID.
# Usage: tools/audit-manifest.sh [--profile bleOnly|connected] path/to/app.apk
set -euo pipefail

PROFILE="bleOnly"
if [ "${1:-}" = "--profile" ]; then
  PROFILE="${2:?missing profile value (bleOnly|connected)}"
  shift 2
fi

APK="${1:?usage: audit-manifest.sh [--profile bleOnly|connected] <apk>}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
AAPT2="$(ls -d "$SDK"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n1 || true)"
if [ -z "${AAPT2}" ] || [ ! -x "${AAPT2}" ]; then
  echo "aapt2 not found under $SDK/build-tools. Set ANDROID_HOME." >&2
  exit 2
fi

case "$PROFILE" in
  bleOnly)
    EXPECTED_PKG="com.nearo.app"
    ALLOWED=(
      "android.permission.BLUETOOTH_SCAN"
      "android.permission.BLUETOOTH_ADVERTISE"
      "android.permission.BLUETOOTH_CONNECT"
      "android.permission.FOREGROUND_SERVICE"
      "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"
      "android.permission.POST_NOTIFICATIONS"
      "android.permission.CAMERA"
    )
    ;;
  connected)
    EXPECTED_PKG="com.nearo.app.connect"
    # Stage A LAN allowlist (ADR-0011 / Owner Decision 2026-12-30):
    # - INTERNET + ACCESS_WIFI_STATE only (zero location, zero NEARBY_WIFI_DEVICES).
    # - CHANGE_WIFI_MULTICAST_STATE and ACCESS_LOCAL_NETWORK remain excluded unless required.
    ALLOWED=(
      "android.permission.BLUETOOTH_SCAN"
      "android.permission.BLUETOOTH_ADVERTISE"
      "android.permission.BLUETOOTH_CONNECT"
      "android.permission.FOREGROUND_SERVICE"
      "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"
      "android.permission.POST_NOTIFICATIONS"
      "android.permission.CAMERA"
      "android.permission.INTERNET"
      "android.permission.ACCESS_WIFI_STATE"
    )
    ;;
  *)
    echo "FAIL: unknown profile '$PROFILE' (expected bleOnly or connected)." >&2
    exit 2
    ;;
esac

ALLOWED_DYNAMIC_PERM="${EXPECTED_PKG}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

ACTUAL_PKG="$("$AAPT2" dump badging "$APK" | sed -nE "s/^package: name='([^']+)'.*/\1/p" | head -n1)"
if [ "$ACTUAL_PKG" != "$EXPECTED_PKG" ]; then
  echo "FAIL [$PROFILE]: expected package '$EXPECTED_PKG', got '$ACTUAL_PKG'." >&2
  exit 1
fi

mapfile -t FOUND < <("$AAPT2" dump permissions "$APK" \
  | sed -nE "s/^uses-permission(-sdk-23)?: name='([^']+)'.*/\2/p" | sort -u)

BAD=()
for perm in "${FOUND[@]}"; do
  ok=0
  for a in "${ALLOWED[@]}"; do [ "$perm" = "$a" ] && ok=1 && break; done
  if [ $ok -eq 0 ] && [ "$perm" = "$ALLOWED_DYNAMIC_PERM" ]; then ok=1; fi
  [ $ok -eq 0 ] && BAD+=("$perm")
done

echo "[$PROFILE] Package: $ACTUAL_PKG"
echo "[$PROFILE] Permissions found (${#FOUND[@]}):"
printf '  %s\n' "${FOUND[@]}"

if [ ${#BAD[@]} -gt 0 ]; then
  echo "FAIL [$PROFILE]: unexpected permissions:" >&2
  printf '  %s\n' "${BAD[@]}" >&2
  exit 1
fi
echo "PASS [$PROFILE]: package ID and permission set within allowed list."
