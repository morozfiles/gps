#!/usr/bin/env bash
set -euo pipefail
source <(sed -n '/^session_tick(){/,/^# Keep the old exclusive guard/{ /^# Keep the old exclusive guard/d; p; }' lpg-monitor/assets/stag-stream.sh)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
lock="$tmp/session"
busy=0
session_legacy_busy(){ [ "$busy" = 1 ]; }
session_tick(){ [ "$1" = 4321 ] && printf '99' || true; }
stat(){ printf '0:700'; }
sleep(){ :; }
mkdir "$lock"
session_recover
[[ ! -e "$lock" ]]
mkdir "$lock"; mkfifo "$lock/input"; : > "$lock/log"
printf '1234 77\n' > "$lock/owner"
session_recover
[[ ! -e "$lock" ]]
mkdir "$lock"; printf '4321 99\n' > "$lock/owner"
if session_recover; then echo 'live owner removed' >&2; exit 1; fi
[[ -d "$lock" ]]
printf '1234 77\n' > "$lock/owner"; busy=1
if session_recover; then echo 'live child removed' >&2; exit 1; fi
busy=0
: > "$lock/rx"
if session_recover; then echo 'unknown diagnostic file removed' >&2; exit 1; fi
rm "$lock/rx"; rm "$lock/owner"; ln -s /dev/null "$lock/log"
if session_recover; then echo 'symlink removed' >&2; exit 1; fi
echo 'PASS: stale STAG locks recover; live or unknown locks preserved'
