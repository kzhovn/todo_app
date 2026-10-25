#!/usr/bin/env bash
# Screenshots a mockup page with headless Chrome, to send with a question (tools/dev_notes.sh message <id> <png>).
# Usage: tools/shoot_mockup.sh <page.html> <out.png> [height]
# ponytail: a fixed-size window, not the full page; pass a height for a long one.
set -euo pipefail
page=$(realpath "$1")
mkdir -p "$(dirname "$2")"
google-chrome --headless=new --disable-gpu --hide-scrollbars --window-size="1400,${3:-2400}" \
    --screenshot="$(realpath -m "$2")" "file://$page" 2>/dev/null
