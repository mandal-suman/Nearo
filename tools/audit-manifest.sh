#!/usr/bin/env bash
# Fails if the APK requests any permission outside the allowed set.
# Usage: tools/audit-manifest.sh path/to/app-release.apk
# Why: dependencies can silently add permissions (INTERNET etc.) via manifest merging.
# [VERIFY] aapt2 output format on your build-tools version.
set -euo pipefail

APK="${1:?usage: audit-manifest.sh <apk>}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
AAPT2="$(ls -d "$SDK"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n1 || true)"
if [ -z "${AAPT2}" ] || [ ! -x "${AAPT2}" ]; then
  echo "aapt2 not found under $SDK/build-tools. Set ANDROID_HOME." >&2
  exit 2
fi

# Allowed set. Must match project.md section 16.
ALLOWED=(
  "android.permission.BLUETOOTH_SCAN"
  "android.permission.BLUETOOTH_ADVERTISE"
  "android.permission.BLUETOOTH_CONNECT"
  "android.permission.FOREGROUND_SERVICE"
  "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"
  "android.permission.POST_NOTIFICATIONS"
  "android.permission.CAMERA"
)
# Signature permission that AndroidX core may add: <applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
# [VERIFY] present in the merged manifest of your build; it is app-private and harmless.
ALLOWED_REGEX='\.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION$'

mapfile -t FOUND < <("$AAPT2" dump permissions "$APK" \
  | sed -nE "s/^uses-permission(-sdk-23)?: name='([^']+)'.*/\2/p" | sort -u)

BAD=()
for perm in "${FOUND[@]}"; do
  ok=0
  for a in "${ALLOWED[@]}"; do [ "$perm" = "$a" ] && ok=1 && break; done
  if [ $ok -eq 0 ] && [[ "$perm" =~ $ALLOWED_REGEX ]]; then ok=1; fi
  [ $ok -eq 0 ] && BAD+=("$perm")
done

echo "Permissions found (${#FOUND[@]}):"
printf '  %s\n' "${FOUND[@]}"

if [ ${#BAD[@]} -gt 0 ]; then
  echo "FAIL: unexpected permissions:" >&2
  printf '  %s\n' "${BAD[@]}" >&2
  exit 1
fi
echo "PASS: permission set within allowed list."
