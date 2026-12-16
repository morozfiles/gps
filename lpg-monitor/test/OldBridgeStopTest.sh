#!/usr/bin/env bash
set -euo pipefail
source <(sed -n '/^session_tick(){/,/^session_legacy_busy(){/{ /^session_legacy_busy(){/d; p; }' lpg-monitor/assets/stag-stream.sh)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
lock="$tmp/lock"; mkdir "$lock"
stat(){ printf '0:700'; }
verified=0
signal_count=0
session_owned_bridge(){ [[ "$verified" == 1 && "$1:$2" == 1234:77 ]]; }
kill(){ [[ "$1:$2" == -TERM:1234 ]] || return 1; signal_count=$((signal_count+1)); }
printf '1234 77\n' > "$lock/owner"
if session_request_old_stop; then echo 'unverified owner signalled'; exit 1; fi
[[ "$signal_count" == 0 ]]
verified=1
session_request_old_stop
[[ "$signal_count" == 1 && -d "$lock" ]]
printf '1234 78\n' > "$lock/owner"
if session_request_old_stop; then echo 'reused pid signalled'; exit 1; fi
[[ "$signal_count" == 1 ]]
rm "$lock/owner"
ln -s /dev/null "$lock/owner"
if session_request_old_stop; then echo 'symlink followed'; exit 1; fi
echo 'PASS: only verified previous bridge gets graceful TERM; guard not removed'
