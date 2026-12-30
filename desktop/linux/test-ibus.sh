#!/usr/bin/env bash
# Test a deb without installing it. The real session's bus, display and input sources are never used.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
root=$(mktemp -d "$PWD/build/ibus-test.XXXXXXXX")
trap 'rm -rf -- "$root"' EXIT
dpkg-deb -x "${1:-build/distributions/flyinput_1.4.0_all.deb}" "$root"
export HOME="$root" XDG_CONFIG_HOME="$root/config" XDG_CACHE_HOME="$root/cache"
export XDG_DATA_HOME="$root/data" XDG_RUNTIME_DIR="$root/run" GSETTINGS_BACKEND=memory
mkdir -m700 "$XDG_RUNTIME_DIR"
unset WAYLAND_DISPLAY IBUS_ADDRESS IBUS_ADDRESS_FILE DBUS_SESSION_BUS_ADDRESS
export IBUS_COMPONENT_PATH="$root/usr/share/ibus/component"
# Change just the two absolute paths in the unpacked test registry; XML-escape spaces and symbols.
/usr/bin/python3 - "$root" <<'PY'
import sys, shlex
from pathlib import Path
import xml.etree.ElementTree as xml
root = Path(sys.argv[1])
path = root / 'usr/share/ibus/component/flyinput.xml'
tree = xml.parse(path)
for element in ('exec', 'engines/engine/icon'):
    node = tree.find(element)
    full = str(root / node.text.lstrip('/'))
    assert Path(full).is_file()
    node.text = shlex.quote(full) if element == 'exec' else full
tree.write(path, encoding='utf-8', xml_declaration=True)
PY
export GTK_IM_MODULE=ibus NO_AT_BRIDGE=1 GIO_USE_VFS=local
xvfb-run -a dbus-run-session -- bash --noprofile --norc -euc '
    ibus-daemon --single --emoji-extension=disable --cache=none --address="unix:path=$XDG_RUNTIME_DIR/ibus.sock" &
    daemon=$!
    trap "kill $daemon 2>/dev/null || true; wait $daemon || true" EXIT
    for i in {1..100}; do
        if [[ -S "$XDG_RUNTIME_DIR/ibus.sock" ]]; then break; fi
        sleep .05
    done
    test -S "$XDG_RUNTIME_DIR/ibus.sock"
    export IBUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/ibus.sock"
    /usr/bin/python3 -I linux/test_ibus.py
'
