#!/bin/bash
# Deploy nexflock to a NetHunter phone over adb:
#   - installs nexflock.py to the Kali chroot's /usr/local/bin/nhnexflock
#   - installs catalog.py + catalog.json + feed.py to the chroot too
#   - installs nexhunt.py to the chroot (nexflock IMPORTS it — mandatory)
#   - keeps a backup copy of nexflock.py on the phone's storage
#   - verifies the copies match by md5
#
# Isolated-per-file `su -c "cat > <path>"` is deliberate — the MagiskSU
# namespace quirk on phones 1 & 2 breaks multi-command `su -c` blocks
# (nexus5-chroot-deploy memory).
#
# Usage:
#   ./deploy.sh                              # sole attached device
#   ANDROID_SERIAL=<serial> ./deploy.sh      # pick a device
#   CHROOT=/data/local/nhsystem/kali-arm64 ./deploy.sh   # non-default chroot
set -e

ADB="adb"
[ -n "$ANDROID_SERIAL" ] && ADB="adb -s $ANDROID_SERIAL"

K="${CHROOT:-/data/local/nhsystem/kali-armhf}"

HERE="$(dirname "$0")"
NEXFLOCK_SRC="$HERE/nexflock.py"
NEXHUNT_SRC="$HERE/../nexhunt/nexhunt.py"
CATALOG_PY_SRC="$HERE/catalog.py"
CATALOG_JSON_SRC="$HERE/catalog.json"
FEED_SRC="$HERE/feed.py"

for src in "$NEXFLOCK_SRC" "$NEXHUNT_SRC" "$CATALOG_PY_SRC" \
           "$CATALOG_JSON_SRC" "$FEED_SRC"; do
    [ -f "$src" ] || { echo "cannot find $src"; exit 1; }
done

echo "Deploying $NEXFLOCK_SRC -> $K/usr/local/bin/nhnexflock"
$ADB exec-in "su -c 'cat > $K/usr/local/bin/nhnexflock; chmod 755 $K/usr/local/bin/nhnexflock'" < "$NEXFLOCK_SRC"

echo "Deploying $NEXHUNT_SRC -> $K/usr/local/bin/nexhunt.py (import dependency)"
$ADB exec-in "su -c 'cat > $K/usr/local/bin/nexhunt.py; chmod 644 $K/usr/local/bin/nexhunt.py'" < "$NEXHUNT_SRC"

echo "Deploying $CATALOG_PY_SRC -> $K/usr/local/bin/catalog.py"
$ADB exec-in "su -c 'cat > $K/usr/local/bin/catalog.py; chmod 644 $K/usr/local/bin/catalog.py'" < "$CATALOG_PY_SRC"

echo "Deploying $CATALOG_JSON_SRC -> $K/usr/local/bin/catalog.json"
$ADB exec-in "su -c 'cat > $K/usr/local/bin/catalog.json; chmod 644 $K/usr/local/bin/catalog.json'" < "$CATALOG_JSON_SRC"

echo "Deploying $FEED_SRC -> $K/usr/local/bin/feed.py"
$ADB exec-in "su -c 'cat > $K/usr/local/bin/feed.py; chmod 644 $K/usr/local/bin/feed.py'" < "$FEED_SRC"

echo "Backing up nexflock.py -> /data/media/0/nethunter/nexflock.py"
$ADB exec-in "su -c 'mkdir -p /data/media/0/nethunter; cat > /data/media/0/nethunter/nexflock.py; chmod 644 /data/media/0/nethunter/nexflock.py'" < "$NEXFLOCK_SRC"

sleep 1

if command -v md5 >/dev/null 2>&1; then
    NEXFLOCK_MD5="$(md5 -q "$NEXFLOCK_SRC")"
    NEXHUNT_MD5="$(md5 -q "$NEXHUNT_SRC")"
    CATALOG_PY_MD5="$(md5 -q "$CATALOG_PY_SRC")"
    CATALOG_JSON_MD5="$(md5 -q "$CATALOG_JSON_SRC")"
    FEED_MD5="$(md5 -q "$FEED_SRC")"
else
    NEXFLOCK_MD5="$(md5sum "$NEXFLOCK_SRC" | cut -d' ' -f1)"
    NEXHUNT_MD5="$(md5sum "$NEXHUNT_SRC" | cut -d' ' -f1)"
    CATALOG_PY_MD5="$(md5sum "$CATALOG_PY_SRC" | cut -d' ' -f1)"
    CATALOG_JSON_MD5="$(md5sum "$CATALOG_JSON_SRC" | cut -d' ' -f1)"
    FEED_MD5="$(md5sum "$FEED_SRC" | cut -d' ' -f1)"
fi
echo "local nhnexflock:    $NEXFLOCK_MD5"
echo "local nexhunt.py:    $NEXHUNT_MD5"
echo "local catalog.py:    $CATALOG_PY_MD5"
echo "local catalog.json:  $CATALOG_JSON_MD5"
echo "local feed.py:       $FEED_MD5"
$ADB shell "su -c '
    echo -n \"chroot nhnexflock:   \"; md5sum $K/usr/local/bin/nhnexflock  | cut -d\" \" -f1
    echo -n \"chroot nexhunt.py:   \"; md5sum $K/usr/local/bin/nexhunt.py  | cut -d\" \" -f1
    echo -n \"chroot catalog.py:   \"; md5sum $K/usr/local/bin/catalog.py  | cut -d\" \" -f1
    echo -n \"chroot catalog.json: \"; md5sum $K/usr/local/bin/catalog.json | cut -d\" \" -f1
    echo -n \"chroot feed.py:      \"; md5sum $K/usr/local/bin/feed.py     | cut -d\" \" -f1
    echo -n \"backup nexflock.py:  \"; md5sum /data/media/0/nethunter/nexflock.py | cut -d\" \" -f1
'"
echo ""
echo "If the md5s match, you're deployed. Verify import + catalog with:"
echo "  adb shell \"su -c 'chroot $K /usr/bin/python3 /usr/local/bin/nhnexflock --json preflight'\""
echo "Expect: preflight_complete{ok:true} and a check{name:catalog_load,status:ok,detail:nexflock-1 ...}"
