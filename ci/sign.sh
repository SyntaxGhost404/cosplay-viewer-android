#!/usr/bin/env bash
# With no supplied keystore the result is a standalone install, signed once.
# Never publish a private key with the APK.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -d "$sdk/build-tools" ]] || { echo "Set ANDROID_HOME to the Android SDK."; exit 1; }
tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
input=app/build/outputs/apk/release/app-release-unsigned.apk
output=build/release/Cosplay.apk
mkdir -p build/release
temporary=$(mktemp -d)
trap 'rm -rf "$temporary"' EXIT
umask 077
if [[ -z "${COSPLAY_KEYSTORE:-}" ]]; then
  COSPLAY_KEYSTORE="$temporary/preview.p12"
  COSPLAY_ALIAS=cosplay
  COSPLAY_STORE_PASSWORD=$(openssl rand -hex 32)
  export COSPLAY_STORE_PASSWORD
  keytool -genkeypair -alias "$COSPLAY_ALIAS" -keystore "$COSPLAY_KEYSTORE" \
    -storetype PKCS12 -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Cosplay preview' \
    -storepass:env COSPLAY_STORE_PASSWORD
  echo 'Using a one time key. Back up Saved before replacing this build.'
fi
: "${COSPLAY_ALIAS:?Set COSPLAY_ALIAS}" "${COSPLAY_STORE_PASSWORD:?Set COSPLAY_STORE_PASSWORD}"
export COSPLAY_KEY_PASSWORD="${COSPLAY_KEY_PASSWORD:-$COSPLAY_STORE_PASSWORD}"
"$tools/zipalign" -P 16 -f 4 "$input" "$temporary/aligned.apk"
"$tools/apksigner" sign --ks "$COSPLAY_KEYSTORE" --ks-key-alias "$COSPLAY_ALIAS" \
  --ks-pass env:COSPLAY_STORE_PASSWORD --key-pass env:COSPLAY_KEY_PASSWORD \
  --v4-signing-enabled false --out "$output" "$temporary/aligned.apk"
"$tools/zipalign" -c -P 16 4 "$output"
"$tools/apksigner" verify --verbose --print-certs "$output"
"$tools/aapt" dump badging "$output" | grep -E '^(package:|sdkVersion:|targetSdkVersion:|uses-permission:|application-label:|launchable-activity:)'
(cd build/release && sha256sum Cosplay.apk | tee SHA256SUMS)
