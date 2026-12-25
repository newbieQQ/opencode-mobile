#!/usr/bin/env bash
set -euo pipefail
umask 077

die() {
  echo "::error::$*" >&2
  exit 1
}

mode=sign
if [ "${1:-}" = "--verify-only" ]; then
  mode=verify
fi
[ $# -eq 2 ] || die "Usage:
  sign-myoc-apk.sh <unsigned.apk> <signed.apk>
  sign-myoc-apk.sh --verify-only <apk>"

: "${MYOC_KEYSTORE_CERT_SHA256:?MYOC_KEYSTORE_CERT_SHA256 is required}"
: "${ANDROID_HOME:?ANDROID_HOME is required}"

apksigner=$(find "$ANDROID_HOME/build-tools" -maxdepth 2 -name apksigner | sort -V | tail -1)
[ -n "$apksigner" ] || die "No apksigner under $ANDROID_HOME/build-tools."

expected_cert=$(printf '%s' "$MYOC_KEYSTORE_CERT_SHA256" | tr -d ':' | tr '[:upper:]' '[:lower:]')
[[ "$expected_cert" =~ ^[0-9a-f]{64}$ ]] || die "MYOC_KEYSTORE_CERT_SHA256 must be a 64-digit hex SHA-256 fingerprint."

verify_signer() {
  local apk=$1 certs cert
  local -a matches
  [ -f "$apk" ] || die "APK not found: $apk"
  certs=$("$apksigner" verify --print-certs "$apk") || die "The APK doesn't verify: $apk"
  mapfile -t matches < <(printf '%s\n' "$certs" | grep -E '^Signer #[0-9]+ certificate SHA-256 digest: [0-9a-fA-F:]+$' || true)
  [ "${#matches[@]}" -eq 1 ] || die "Expected exactly one signer certificate SHA-256 digest, found ${#matches[@]}."
  cert=$(printf '%s\n' "${matches[0]}" | sed -E 's/^Signer #[0-9]+ certificate SHA-256 digest: //' | tr -d ':' | tr '[:upper:]' '[:lower:]')
  [[ "$cert" =~ ^[0-9a-f]{64}$ ]] || die "Signer certificate SHA-256 digest is not 64 hex digits."
  [ "$cert" = "$expected_cert" ] || die "The APK certificate $cert does not match $expected_cert."
}

if [ "$mode" = "verify" ]; then
  verify_signer "$2"
  echo "Verified $2 with the MYOC key."
  exit 0
fi

: "${MYOC_KEYSTORE_BASE64:?MYOC_KEYSTORE_BASE64 is required}"
: "${MYOC_KEYSTORE_PASSWORD:?MYOC_KEYSTORE_PASSWORD is required}"
input=$1
output=$2
[ -f "$input" ] || die "Unsigned APK not found: $input"

zipalign=$(find "$ANDROID_HOME/build-tools" -maxdepth 2 -name zipalign | sort -V | tail -1)
[ -n "$zipalign" ] || die "No zipalign under $ANDROID_HOME/build-tools."

tmpdir=$(mktemp -d)
trap 'rm -rf "$tmpdir"' EXIT
keystore="$tmpdir/keystore.p12"
aligned="$tmpdir/aligned.apk"

printf '%s' "$MYOC_KEYSTORE_BASE64" | base64 -d > "$keystore"
unset MYOC_KEYSTORE_BASE64

"$zipalign" -f -P 16 4 "$input" "$aligned"

key_pass_var=MYOC_KEYSTORE_PASSWORD
if [ -n "${MYOC_KEY_PASSWORD:-}" ]; then
  key_pass_var=MYOC_KEY_PASSWORD
fi

sign_args=(
  sign
  --ks "$keystore"
  --ks-type PKCS12
  --ks-pass "env:MYOC_KEYSTORE_PASSWORD"
  --key-pass "env:$key_pass_var"
  --out "$output"
)
if [ -n "${MYOC_KEY_ALIAS:-}" ]; then
  sign_args+=(--ks-key-alias "$MYOC_KEY_ALIAS")
fi
"$apksigner" "${sign_args[@]}" "$aligned"
unset MYOC_KEYSTORE_PASSWORD MYOC_KEY_PASSWORD

"$zipalign" -c -P 16 -v 4 "$output" || die "The signed APK is not 16 KiB page aligned."
verify_signer "$output"
echo "Signed $output with the MYOC key."
