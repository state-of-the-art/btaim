#!/usr/bin/env bash
#
# Builds the release APK of btaim and signs it with the release keystore.
#
#   ./build.sh
#
# Asks for the keystore password, runs the unit tests, builds the release APK and writes the
# signed result to ./btaim-<version>.apk. The password is never stored and never put on a
# command line.
#
# Optional environment:
#   KEYSTORE      keystore file   (default: ~/Documents/state-of-the-art_release.keystore)
#   KEY_ALIAS     key to sign with (default: the only key in the keystore; asked if there are several)
#   ANDROID_HOME  Android SDK     (default: sdk.dir from local.properties)

set -euo pipefail
cd "$(dirname "$0")"

KEYSTORE="${KEYSTORE:-$HOME/Documents/state-of-the-art_release.keystore}"

die() { echo "build.sh: $*" >&2; exit 1; }

# Reads a secret into REPLY without showing it. Works from a terminal and from a pipe.
ask() {
    if [ -t 0 ]; then
        IFS= read -rsp "$1" REPLY || die "no password given"
        echo >&2
    else
        IFS= read -r REPLY || die "no password given"
    fi
}

KS_PASS=""
KEY_PASS=""
trap 'KS_PASS=""; KEY_PASS=""; REPLY=""' EXIT

# --- what we need -------------------------------------------------------------------------------

[ -f "$KEYSTORE" ] || die "keystore not found: $KEYSTORE"
command -v keytool >/dev/null || die "keytool not found; install a JDK"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] && [ -f local.properties ]; then
    SDK="$(sed -n 's/^sdk\.dir=//p' local.properties | tail -n 1)"
fi
[ -n "$SDK" ] && [ -d "$SDK/build-tools" ] || die "Android SDK not found; set ANDROID_HOME or sdk.dir in local.properties"

# Newest build-tools that have everything.
TOOLS=""
while IFS= read -r dir; do
    if [ -x "$dir/apksigner" ] && [ -x "$dir/zipalign" ] && [ -x "$dir/aapt2" ]; then TOOLS="${dir%/}"; break; fi
done < <(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -rV)
[ -n "$TOOLS" ] || die "no build-tools with apksigner, zipalign and aapt2 in $SDK/build-tools"

# --- keystore -----------------------------------------------------------------------------------

ask "Password for $(basename "$KEYSTORE"): "
KS_PASS="$REPLY"
[ -n "$KS_PASS" ] || die "empty password"

if ! LISTING="$(BTAIM_KS_PASS="$KS_PASS" keytool -list -v -keystore "$KEYSTORE" -storepass:env BTAIM_KS_PASS -J-Duser.language=en 2>&1)"; then
    echo "$LISTING" | grep -m 1 -i "error" >&2 || true
    die "could not open the keystore; wrong password?"
fi

# Only entries that hold a private key can sign.
ALIASES=()
while IFS= read -r line; do ALIASES+=("$line"); done < <(
    printf '%s\n' "$LISTING" | awk '/^Alias name: /{alias = substr($0, 13)} /^Entry type: PrivateKeyEntry/{print alias}'
)
[ "${#ALIASES[@]}" -gt 0 ] || die "the keystore holds no private key"

ALIAS="${KEY_ALIAS:-}"
if [ -n "$ALIAS" ]; then
    printf '%s\n' "${ALIASES[@]}" | grep -qxF -- "$ALIAS" || die "no key '$ALIAS' in the keystore; it has:$(printf " '%s'" "${ALIASES[@]}")"
elif [ "${#ALIASES[@]}" -eq 1 ]; then
    ALIAS="${ALIASES[0]}"
elif [ -t 0 ]; then
    echo "The keystore holds several keys. Sign with:" >&2
    select choice in "${ALIASES[@]}"; do
        if [ -n "$choice" ]; then ALIAS="$choice"; break; fi
    done
    [ -n "$ALIAS" ] || die "no key chosen"
else
    die "the keystore holds several keys:$(printf " '%s'" "${ALIASES[@]}"); choose one with KEY_ALIAS=..."
fi
echo "Signing key: $ALIAS"

# --- build --------------------------------------------------------------------------------------

UNSIGNED="app/build/outputs/apk/release/app-release-unsigned.apk"
ALIGNED="app/build/outputs/apk/release/app-release-aligned.apk"
rm -f "$UNSIGNED" "$ALIGNED"

echo "Testing and building..."
./gradlew --console=plain -q :app:testDebugUnitTest :app:assembleRelease -Pbtaim.unsigned=true
[ -f "$UNSIGNED" ] || die "the build did not produce $UNSIGNED"

VERSION="$("$TOOLS/aapt2" dump badging "$UNSIGNED" | sed -n "s/^package:.* versionName='\([^']*\)'.*/\1/p")"
OUT="btaim-${VERSION:-release}.apk"

# --- sign ---------------------------------------------------------------------------------------

"$TOOLS/zipalign" -f 4 "$UNSIGNED" "$ALIGNED"

sign() { # sign <key password>
    BTAIM_KS_PASS="$KS_PASS" BTAIM_KEY_PASS="$1" "$TOOLS/apksigner" sign \
        --ks "$KEYSTORE" --ks-key-alias "$ALIAS" \
        --ks-pass env:BTAIM_KS_PASS --key-pass env:BTAIM_KEY_PASS \
        --v4-signing-enabled false \
        --out "$OUT" "$ALIGNED"
}

rm -f "$OUT"
# Most keystores use one password for the store and the key; ask for the key's only if that fails.
if ! ERROR="$(sign "$KS_PASS" 2>&1)"; then
    if grep -qiE "UnrecoverableKey|recover key|key password|wrong password" <<<"$ERROR"; then
        ask "Password for the key '$ALIAS' (it differs from the keystore's): "
        KEY_PASS="$REPLY"
        sign "$KEY_PASS" >/dev/null 2>&1 || die "signing failed; wrong password for the key '$ALIAS'?"
    else
        echo "$ERROR" >&2
        die "signing failed"
    fi
fi
rm -f "$ALIGNED"

"$TOOLS/apksigner" verify "$OUT" >/dev/null || die "the signed APK does not verify"

echo
echo "Signed: $(pwd)/$OUT ($(du -h "$OUT" | cut -f1))"
# The wording before "certificate" differs between apksigner versions and signature schemes.
"$TOOLS/apksigner" verify --print-certs "$OUT" | sed -n -e 's/^.*certificate DN: /  signer:  /p' -e 's/^.*certificate SHA-256 digest: /  SHA-256: /p' | awk '!seen[$0]++'
echo "Install: adb install -r $OUT"
echo "  (a copy signed with another key, e.g. a debug build, has to be uninstalled first)"
