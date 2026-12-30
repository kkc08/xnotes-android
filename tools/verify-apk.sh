#!/usr/bin/env bash
# Verifies an Android APK's ZIP integrity, resources.arsc storage, zipalign alignment,
# manifest metadata, provider authorities, exported flags, 16 KB ELF page alignment,
# and (when --signed is passed) APK Signature Scheme v1/v2/v3 via apksigner.
#
# Usage:
#   tools/verify-apk.sh <apk> --package <id> --version-code <n> --abis <comma-list> \
#       [--signed] [--expected-sha256 <hex>] [--allow-debuggable]
set -euo pipefail

APK="${1:?Missing APK path}"
shift

EXPECTED_PKG=""
EXPECTED_VC=""
EXPECTED_ABIS=""
SIGNED=false
EXPECTED_SHA256=""
ALLOW_DEBUGGABLE=false
EXPECT_PROFILE=false
EXPECTED_LABEL=""
SPOTIFY_MODE=""

while [ $# -gt 0 ]; do
  case "$1" in
    --package) EXPECTED_PKG="$2"; shift 2 ;;
    --version-code) EXPECTED_VC="$2"; shift 2 ;;
    --abis) EXPECTED_ABIS="$2"; shift 2 ;;
    --label) EXPECTED_LABEL="$2"; shift 2 ;;
    --signed) SIGNED=true; shift ;;
    --expected-sha256) EXPECTED_SHA256="$(echo "$2" | tr '[:upper:]' '[:lower:]' | tr -d ':')"; shift 2 ;;
    --allow-debuggable) ALLOW_DEBUGGABLE=true; shift ;;
    --expect-profile) EXPECT_PROFILE=true; shift ;;
    --expect-spotify) SPOTIFY_MODE="expect"; shift ;;
    --forbid-spotify) SPOTIFY_MODE="forbid"; shift ;;
    *) echo "::error::Unknown option: $1" >&2; exit 2 ;;
  esac
done

[ -f "$APK" ] || { echo "::error::APK not found: $APK" >&2; exit 1; }

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
BT_DIR=$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -n 1 || true)
[ -n "$BT_DIR" ] || { echo "::error::No Android SDK build-tools found under $SDK" >&2; exit 1; }

AAPT2="$BT_DIR/aapt2"
ZIPALIGN="$BT_DIR/zipalign"
APKSIGNER="$BT_DIR/apksigner"

NAME=$(basename "$APK")
SIZE=$(wc -c < "$APK" | tr -d ' ')
FAILS=()

fail() {
  echo "::error::[$NAME] $1" >&2
  FAILS+=("$1")
}

# 1. ZIP integrity, duplicate entries, required files, resources.arsc compression, and 16 KB ELF alignment.
ELF_STATUS=$(python3 - "$APK" <<'PY'
import os, struct, sys, zipfile

apk = sys.argv[1]
errs = []
elf_checked = 0
elf_warnings = []

try:
    with zipfile.ZipFile(apk, "r") as zf:
        bad = zf.testzip()
        if bad is not None:
            errs.append(f"corrupt ZIP entry: {bad}")
        infos = zf.infolist()
        names = [i.filename for i in infos]
        seen = set()
        dups = set()
        for n in names:
            if n in seen:
                dups.add(n)
            seen.add(n)
        if dups:
            errs.append(f"duplicate ZIP entries: {sorted(dups)[:5]}")
        for req in ("AndroidManifest.xml", "resources.arsc", "classes.dex"):
            if req not in seen:
                errs.append(f"missing required entry: {req}")
        if "resources.arsc" in seen:
            ri = zf.getinfo("resources.arsc")
            if ri.compress_type != zipfile.ZIP_STORED:
                errs.append(f"resources.arsc is compressed (method={ri.compress_type}); must be uncompressed for targetSdk>=30")
        # Check 64-bit ELF PT_LOAD alignment >= 16384 (16 KB page-size requirement on Android 15/16).
        for info in infos:
            if not info.filename.startswith(("lib/arm64-v8a/", "lib/x86_64/")) or not info.filename.endswith(".so"):
                continue
            data = zf.read(info.filename)
            if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:
                errs.append(f"invalid ELF64 binary: {info.filename}")
                continue
            elf_checked += 1
            endian = "<" if data[5] == 1 else ">"
            e_phoff = struct.unpack_from(endian + "Q", data, 32)[0]
            e_phentsize, e_phnum = struct.unpack_from(endian + "HH", data, 54)
            for idx in range(e_phnum):
                off = e_phoff + idx * e_phentsize
                p_type = struct.unpack_from(endian + "I", data, off)[0]
                if p_type == 1:  # PT_LOAD
                    p_align = struct.unpack_from(endian + "Q", data, off + 48)[0]
                    if p_align < 16384:
                        elf_warnings.append(f"{info.filename} PT_LOAD#{idx} p_align={p_align}")
except zipfile.BadZipFile as e:
    errs.append(f"bad ZIP file: {e}")

for e in errs:
    print(f"::error::[{os.path.basename(apk)}] {e}", file=sys.stderr)
if errs:
    sys.exit(1)
if elf_warnings:
    print("WARN:" + "; ".join(elf_warnings[:6]))
else:
    print(f"OK({elf_checked} 64-bit .so >=16KB)")
PY
) || fail "ZIP/ELF check failed (see errors above)"

if [[ "$ELF_STATUS" == WARN:* ]]; then
  echo "::warning::[$NAME] 16KB ELF alignment warning: ${ELF_STATUS#WARN:}"
fi

# 2. zipalign verification (4-byte; required for uncompressed resources.arsc on targetSdk >= 30).
if ! "$ZIPALIGN" -c -p 4 "$APK" >/dev/null 2>&1; then
  fail "zipalign -c -p 4 failed"
fi

# 3. Manifest & badging checks via aapt2.
BADGING=$("$AAPT2" dump badging "$APK")
XMLTREE=$("$AAPT2" dump xmltree "$APK" --file AndroidManifest.xml)

PKG=$(echo "$BADGING" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)
VC=$(echo "$BADGING" | sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" | head -n 1)
VN=$(echo "$BADGING" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -n 1)
MIN_SDK=$(echo "$BADGING" | sed -n "s/^\(sdkVersion\|minSdkVersion\):'\([^']*\)'.*/\2/p" | head -n 1)
TGT_SDK=$(echo "$BADGING" | sed -n "s/^targetSdkVersion:'\([^']*\)'.*/\1/p" | head -n 1)
LABEL=$(echo "$BADGING" | sed -n "s/^application-label:'\([^']*\)'.*/\1/p" | head -n 1)
ABIS=$(echo "$BADGING" | sed -n "s/^native-code: //p" | tr -d "'" | tr ' ' '\n' | sed '/^$/d' | sort | paste -sd, -)

[ -z "$EXPECTED_PKG" ] || [ "$PKG" = "$EXPECTED_PKG" ] || fail "package=$PKG expected=$EXPECTED_PKG"
[ -z "$EXPECTED_VC" ] || [ "$VC" = "$EXPECTED_VC" ] || fail "versionCode=$VC expected=$EXPECTED_VC"
[ -z "$EXPECTED_LABEL" ] || [ "$LABEL" = "$EXPECTED_LABEL" ] || fail "label=$LABEL expected=$EXPECTED_LABEL"
[ -n "$MIN_SDK" ] && [ "$MIN_SDK" -eq 26 ] || fail "minSdk=$MIN_SDK expected=26"
[ -n "$TGT_SDK" ] && [ "$TGT_SDK" -eq 36 ] || fail "targetSdk=$TGT_SDK expected=36"

if [ "$ALLOW_DEBUGGABLE" = false ] && grep -q '^application-debuggable' <<< "$BADGING"; then
  fail "APK has application-debuggable set"
fi
if grep -qE 'android:testOnly.*(true|0xffffffff)' <<< "$XMLTREE"; then
  fail "APK has android:testOnly=true"
fi
if [ -n "$EXPECTED_ABIS" ]; then
  EXP_SORTED=$(echo "$EXPECTED_ABIS" | tr ',' '\n' | sort | paste -sd, -)
  [ "$ABIS" = "$EXP_SORTED" ] || fail "native-code=$ABIS expected=$EXP_SORTED"
fi

if [ "$SPOTIFY_MODE" = "expect" ]; then
  grep -q 'SpotifyPlaybackService' <<< "$XMLTREE" || fail "missing SpotifyPlaybackService in Spotify edition"
  grep -q 'FOREGROUND_SERVICE_MEDIA_PLAYBACK' <<< "$XMLTREE" || fail "missing FOREGROUND_SERVICE_MEDIA_PLAYBACK in Spotify edition"
elif [ "$SPOTIFY_MODE" = "forbid" ]; then
  if grep -q 'SpotifyPlaybackService' <<< "$XMLTREE"; then
    fail "SpotifyPlaybackService must not be present in no-Spotify edition"
  fi
  if grep -q 'FOREGROUND_SERVICE_MEDIA_PLAYBACK' <<< "$XMLTREE"; then
    fail "FOREGROUND_SERVICE_MEDIA_PLAYBACK must not be present in no-Spotify edition"
  fi
  if grep -q 'android.permission.WAKE_LOCK' <<< "$XMLTREE"; then
    fail "WAKE_LOCK must not be present in no-Spotify edition"
  fi
fi

# Verify providers, an enabled MAIN/LAUNCHER entry (activity or activity-alias),
# and android:exported on every component containing an intent-filter.
XMLTREE_DATA="$XMLTREE" python3 - "$PKG" <<'PY' || fail "manifest xmltree check failed"
import os, re, sys

pkg = sys.argv[1]
raw = os.environ["XMLTREE_DATA"]
lines = raw.splitlines()
errs = []
enabled_launchers = []
editor_info = {}

for auth in (f"{pkg}.fileprovider", f"{pkg}.documents"):
    if f'"{auth}"' not in raw:
        errs.append(f"missing expected provider authority: {auth}")

stack = []
comp_tags = {"activity", "activity-alias", "service", "receiver", "provider"}

def close_node(node):
    if node["tag"] in comp_tags:
        if node["has_if"] and not node["has_exported"]:
            errs.append(f"<{node['tag']} {node['name']}> has intent-filter without android:exported")
        if node["tag"] in {"activity", "activity-alias"} and node["enabled"] and node["is_launcher"]:
            enabled_launchers.append(node["name"])
        if node["tag"] == "activity" and node["name"].endswith(".EditorActivity"):
            editor_info.update(node)
    elif node["tag"] == "intent-filter" and stack and stack[-1]["tag"] in comp_tags:
        if node.get("has_main") and node.get("has_launcher_cat"):
            stack[-1]["is_launcher"] = True
        stack[-1].setdefault("filters", []).append({
            "actions": set(node.get("actions", ())),
            "categories": set(node.get("categories", ())),
            "mimes": set(node.get("mimes", ())),
        })

for line in lines:
    indent = len(line) - len(line.lstrip(" "))
    s = line.strip()
    m_el = re.match(r'^E:\s+([a-zA-Z0-9_-]+)', s)
    if m_el:
        tag = m_el.group(1)
        while stack and stack[-1]["indent"] >= indent:
            close_node(stack.pop())
        node = {
            "tag": tag, "indent": indent, "name": "?",
            "has_if": False, "has_exported": False,
            "enabled": True, "is_launcher": False,
            "has_main": False, "has_launcher_cat": False,
            "show_when_locked": False, "turn_screen_on": False,
            "actions": [], "categories": [], "mimes": [],
            "filters": [],
        }
        if tag == "intent-filter" and stack and stack[-1]["tag"] in comp_tags:
            stack[-1]["has_if"] = True
        stack.append(node)
    elif s.startswith("A:") and stack:
        top = stack[-1]
        if top["tag"] in comp_tags:
            if "name(" in s and "android" in s.split("name(")[0]:
                mn = re.search(r'"([^"]+)"', s)
                if mn:
                    top["name"] = mn.group(1)
            elif "exported(" in s and "android" in s.split("exported(")[0]:
                top["has_exported"] = True
            elif "enabled(" in s and "android" in s.split("enabled(")[0]:
                if re.search(r'(?:=|0x12\))(?:false|0x0)\b', s, re.I):
                    top["enabled"] = False
            elif "showWhenLocked(" in s and "android" in s.split("showWhenLocked(")[0]:
                if re.search(r'(?:=|0x12\))(?:true|0x1|0xffffffff|-1)\b', s, re.I):
                    top["show_when_locked"] = True
            elif "turnScreenOn(" in s and "android" in s.split("turnScreenOn(")[0]:
                if re.search(r'(?:=|0x12\))(?:true|0x1|0xffffffff|-1)\b', s, re.I):
                    top["turn_screen_on"] = True
        elif top["tag"] in {"action", "category"} and len(stack) >= 2 and stack[-2]["tag"] == "intent-filter":
            mv = re.search(r'"([^"]+)"', s)
            if mv and top["tag"] == "action" and "name(" in s:
                stack[-2]["actions"].append(mv.group(1))
            elif mv and top["tag"] == "category" and "name(" in s:
                stack[-2]["categories"].append(mv.group(1))
            if '"android.intent.action.MAIN"' in s:
                stack[-2]["has_main"] = True
            elif '"android.intent.category.LAUNCHER"' in s:
                stack[-2]["has_launcher_cat"] = True
        elif top["tag"] == "data" and len(stack) >= 2 and stack[-2]["tag"] == "intent-filter":
            if "mimeType(" in s:
                mm = re.search(r'"([^"]+)"', s)
                if mm:
                    stack[-2]["mimes"].append(mm.group(1))

while stack:
    close_node(stack.pop())

if not enabled_launchers:
    errs.append("no enabled MAIN/LAUNCHER activity or activity-alias found")

if not editor_info:
    errs.append("missing .EditorActivity in manifest")
else:
    filters = editor_info.get("filters", [])
    if not any("android.intent.action.CREATE_NOTE" in f["actions"] and "android.intent.category.DEFAULT" in f["categories"] for f in filters):
        errs.append(".EditorActivity missing ACTION_CREATE_NOTE + CATEGORY_DEFAULT intent-filter")
    if not editor_info.get("show_when_locked") or not editor_info.get("turn_screen_on"):
        errs.append(".EditorActivity missing showWhenLocked/turnScreenOn required for ROLE_NOTES")
    if not any("android.intent.action.SEND" in f["actions"] and "text/plain" in f["mimes"] for f in filters):
        errs.append(".EditorActivity missing ACTION_SEND text/plain intent-filter")
    if not any("android.intent.action.SEND" in f["actions"] and "image/*" in f["mimes"] for f in filters):
        errs.append(".EditorActivity missing ACTION_SEND image/* intent-filter")
    if not any("android.intent.action.VIEW" in f["actions"] and "text/plain" in f["mimes"] for f in filters):
        errs.append(".EditorActivity missing ACTION_VIEW text/plain intent-filter")
if 'QuickNoteTileService' not in raw or 'android.service.quicksettings.action.QS_TILE' not in raw:
    errs.append("missing QuickNoteTileService QS_TILE declaration")

if errs:
    for e in errs:
        print(f"::error::[manifest] {e}", file=sys.stderr)
    sys.exit(1)
PY

# 4. Signature verification.
SIG_SUMMARY="unsigned"
if [ "$SIGNED" = true ]; then
  VERIFY_OUT=$("$APKSIGNER" verify --verbose --print-certs "$APK" 2>&1) || {
    fail "apksigner verify failed: $(echo "$VERIFY_OUT" | tr '\n' ' ' | cut -c1-400)"
    VERIFY_OUT=""
  }
  if [ -n "$VERIFY_OUT" ]; then
    V1=$(grep -q 'v1 scheme (JAR signing): true' <<< "$VERIFY_OUT" && echo "v1" || echo "")
    V2=$(grep -q 'v2 scheme (APK Signature Scheme v2): true' <<< "$VERIFY_OUT" && echo "v2" || echo "")
    V3=$(grep -q 'v3 scheme (APK Signature Scheme v3): true' <<< "$VERIFY_OUT" && echo "v3" || echo "")
    SIGNERS=$(sed -n 's/^Number of signers: //p' <<< "$VERIFY_OUT" | head -n 1 || true)
    CERT_SHA=$(VERIFY_DATA="$VERIFY_OUT" python3 - <<'PY'
import os, re
raw = os.environ.get("VERIFY_DATA", "")
m = re.search(r'Signer\s*#1[^\n]*SHA-256\s+digest:\s*([0-9a-fA-F:]+)', raw, re.I)
if not m:
    m = re.search(r'certificate\s+SHA-256\s+digest:\s*([0-9a-fA-F:]+)', raw, re.I)
print(m.group(1).replace(":", "").lower() if m else "")
PY
)
    [ "$V2" = "v2" ] || fail "missing APK Signature Scheme v2 (required for targetSdk >= 30)"
    [ "$V3" = "v3" ] || fail "missing APK Signature Scheme v3"
    [ "$SIGNERS" = "1" ] || fail "expected 1 signer, got ${SIGNERS:-0}"
    if [ -n "$EXPECTED_SHA256" ] && [ "$CERT_SHA" != "$EXPECTED_SHA256" ]; then
      SNIP=$(grep -iE 'signer|sha-256|verified' <<< "$VERIFY_OUT" | tr '\n' ' ' | cut -c1-400 || true)
      fail "signer SHA-256=$CERT_SHA expected=$EXPECTED_SHA256 (out: $SNIP)"
    fi
    SCHEMES=$(printf '%s\n' "$V1" "$V2" "$V3" | sed '/^$/d' | paste -sd+ -)
    SIG_SUMMARY="signed(${SCHEMES} sha256=${CERT_SHA:0:12}...)"
  fi
fi

HAS_PROF=$(python3 -c 'import sys, zipfile; z=zipfile.ZipFile(sys.argv[1]); print("yes" if "assets/dexopt/baseline.prof" in z.namelist() else "no")' "$APK")
if [ "$EXPECT_PROFILE" = true ] && [ "$HAS_PROF" != "yes" ]; then
  fail "missing assets/dexopt/baseline.prof (ART baseline profile)"
fi

if [ ${#FAILS[@]} -gt 0 ]; then
  exit 1
fi

MB=$(python3 -c "print(f'{$SIZE/1048576:.1f} MB')")
echo "::notice::VERIFIED $NAME | $MB ($SIZE B) | pkg=$PKG | v=$VN ($VC) | label=$LABEL | sdk=$MIN_SDK..$TGT_SDK | abis=$ABIS | $SIG_SUMMARY | elf=$ELF_STATUS | prof=$HAS_PROF | zipalign=ok"
