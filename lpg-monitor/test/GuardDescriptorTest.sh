#!/bin/mksh
set -eu
# Exercise the production helper under Android's shell family.
eval "$(sed -n '/^session_flock(){/,/^}/p' lpg-monitor/assets/stag-stream.sh)"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
exec 9>>"$tmp/guard"
# Same command substitution as in the production bridge.
result=$(session_flock -n 2>&1) || { echo "$result" >&2; exit 1; }
# Independent open description must be refused while parent holds guard.
if (exec 8>>"$tmp/guard"; flock -n 0 <&8); then
 echo "exclusive guard was not held" >&2; exit 1
fi
session_flock -u
exec 9>&-
# Same inode is now available, without deleting or bypassing the guard.
(exec 8>>"$tmp/guard"; flock -n 0 <&8)
echo "PASS: mksh flock descriptor explicitly inherited; contention and release verified"
