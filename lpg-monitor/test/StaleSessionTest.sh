#!/usr/bin/env bash
set -euo pipefail
source <(sed -n '/^session_tick(){/,/^# Android mksh marks/{ /^# Android mksh marks/d; p; }' lpg-monitor/assets/stag-stream.sh)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
legacy="$tmp/legacy"
mkdir "$legacy"
# An arbitrary leftover file or stale owner does not refuse admission.
printf '1234 77\n' > "$legacy/owner"
: > "$legacy/unknown"
mkfifo "$legacy/input"
session_tick(){ if [[ "$1" == 4321 ]]; then printf '99'; fi; }
busy=0
session_fifo_holder(){ [[ "$busy" == 1 ]]; }
session_request_old_stop(){ :; }
if session_existing_busy "$legacy"; then echo 'stale directory refused'; exit 1; fi
[[ -d "$legacy" ]]
work=$(mktemp -d "$legacy.session.XXXXXX")
[[ "$work" != "$legacy" && -d "$work" ]]
printf '4321 99\n' > "$legacy/owner"
if ! session_existing_busy "$legacy"; then echo 'live owner admitted'; exit 1; fi
printf '1234 77\n' > "$legacy/owner"
busy=1
if ! session_existing_busy "$legacy"; then echo 'live FIFO admitted'; exit 1; fi
busy=0
for ((i=0;i<50;i++)); do
 if session_existing_busy "$legacy"; then exit 1; fi
 dir=$(mktemp -d "$legacy.session.XXXXXX")
 rmdir "$dir"
done
echo 'PASS: 50 retries with residual directory; live owners and FIFO clients refused'
