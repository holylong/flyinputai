#!/usr/bin/env bash
# Called by :desktop:deb. Stages only in the build directory; no maintainer scripts or root needed.
set -euo pipefail
umask 022
version=$1
jar=$2
cd "$(dirname "$0")/.."
mkdir -p build/distributions
root=$(mktemp -d build/deb.XXXXXXXX)
trap 'rm -rf -- "$root"' EXIT
chmod 0755 "$root"
install -Dm644 "$jar" "$root/usr/share/flyinput/flyinput.jar"
install -Dm755 linux/ibus_engine.py "$root/usr/libexec/ibus-engine-flyinput"
install -Dm644 linux/flyinput.desktop "$root/usr/share/applications/flyinput.desktop"
install -Dm644 linux/flyinput.svg "$root/usr/share/icons/hicolor/scalable/apps/flyinput.svg"
install -d "$root/usr/share/ibus/component" "$root/DEBIAN"
sed "s/@VERSION@/$version/g" linux/flyinput.xml > "$root/usr/share/ibus/component/flyinput.xml"
cat > "$root/DEBIAN/control" <<EOF
Package: flyinput
Version: $version
Architecture: all
Maintainer: FlyInput <maintainer@flyinput.invalid>
Section: utils
Priority: optional
Installed-Size: $(du -sk "$root/usr" | cut -f1)
Depends: ibus (>= 1.5.27), python3 (>= 3.10), python3-gi, gir1.2-ibus-1.0, java17-runtime
Recommends: fonts-noto-cjk
Description: FlyInput offline Pinyin keyboard
 Chinese Pinyin, initials and T9 input for IBus, plus a portable typing
 window with English completions. No network or account required.
EOF
dpkg-deb --root-owner-group --build "$root" "build/distributions/flyinput_${version}_all.deb"
