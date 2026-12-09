#!/usr/bin/env bash
set -euo pipefail
# Exercise the actual identity selector with a simulated process table
# based on the recorded FYT parent/child topology. No device access.
source <(sed -n '/^blink_listener_inode(){/,/^initial_blink=/{ /^initial_blink=/d; p; }' lpg-monitor/assets/stag-stream.sh)
sock=/dev/socket/goc_spp
scenario=normal
blink_listener_inode(){
 case "$scenario" in no_listener) return 0;; multiple) printf '42276\n42277\n';; *) printf '42276\n';; esac
}
getprop(){ printf '964\n'; }
pidof(){ printf '1243 964\n'; }
readlink(){
 case "$1" in
 /proc/964/exe|/proc/1243/exe) printf '/system/bin/blink\n';;
 *) return 1;;
 esac
}
blink_has_listener(){
 case "$scenario" in
 normal) [[ "$1" == 1243 && "$2" == 42276 ]];;
 ambiguous) [[ "$2" == 42276 ]];;
 *) return 1;;
 esac
}
awk(){ printf '123456\n'; }
[[ "$(blink_identity)" == "1243:123456" ]]
scenario=ambiguous
if blink_identity; then echo 'ambiguous owner accepted' >&2; exit 1; fi
scenario=no_listener
if blink_identity; then echo 'missing listener accepted' >&2; exit 1; fi
scenario=multiple
if blink_identity; then echo 'multiple listeners accepted' >&2; exit 1; fi
scenario=no_owner
if blink_identity; then echo 'unverified owner accepted' >&2; exit 1; fi
echo 'PASS: FYT parent/child socket ownership; ambiguous or absent listener rejected'
