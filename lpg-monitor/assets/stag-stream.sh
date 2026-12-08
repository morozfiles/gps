# Fixed local STAG reader bridge. stdin accepts only INIT/INFO/LIVE/STOP.
# stdout contains only bytes from the selected socket; status is on stderr.
[ "$(id -u)" = 0 ] || exit 1
mac=142B2FD95496; sock=/dev/socket/goc_spp
[ "$(getprop init.svc.blink)" = running ] && [ -S "$sock" ] || { echo NO_GOC_SOCKET >&2; exit 1; }
[ "$(sha256sum /system/bin/blink | cut -d ' ' -f 1)" = 3c5d996500a560fd3301f62728b8d0b2ea87e2ba3852bd285f495607575c8d7a ] || { echo DIFFERENT_BLINK >&2; exit 1; }
boot=$(cat /proc/sys/kernel/random/boot_id)
[ -n "$boot" ] || exit 1
lock=/data/local/tmp/fyt-remote-$boot
(umask 077; mkdir "$lock") || { echo SESSION_LOCKED >&2; exit 1; }
job=; capture=; clean=0; opened=0; confirmed=0; closing=0
cleanup(){
 [ "$closing" = 0 ] || return
 closing=1
 # Observe the target only. Closing the transport is not proof of remote SPP release.
 if [ -n "$capture" ]; then kill "$capture" 2>/dev/null; wait "$capture" 2>/dev/null; capture=; fi
 : > "$lock/log"
 timeout 9 logcat -v threadtime -T 1 -s blink </dev/null > "$lock/log" 2>/dev/null 4>&- & capture=$!
 sleep 0.2
 baseline=$(wc -l < "$lock/log")
 if [ "$opened" = 1 ]; then exec 4>&-; fi
 # Give netcat a chance to finish on EOF, then terminate only our owned process.
 if [ -n "$job" ]; then
  for t in $(seq 1 5); do kill -0 "$job" 2>/dev/null || break; sleep 0.2; done
  if kill -0 "$job" 2>/dev/null; then kill "$job" 2>/dev/null; fi
  for t in $(seq 1 5); do kill -0 "$job" 2>/dev/null || break; sleep 0.2; done
  if kill -0 "$job" 2>/dev/null; then kill -KILL "$job" 2>/dev/null; fi
  wait "$job" 2>/dev/null
 fi
 echo LOCAL_CLOSE_DONE >&2
 released=0
 if [ "$confirmed" = 1 ]; then
  for t in $(seq 1 10); do
   if tail -n +$((baseline+1)) "$lock/log" | grep -i "$mac" | grep -Ei 'on_spp_disconnected|spp.*disconnected|acl.*disconnect.*(complete|success)' >/dev/null; then released=1; break; fi
   sleep 0.4
  done
 fi
 tail -n +$((baseline+1)) "$lock/log" | grep -i "$mac" | grep -Ei 'spp|acl|disconnect' | tail -n 12 | while IFS= read -r line; do printf 'RELEASE_EVENT %s\n' "$line" >&2; done
 [ -z "$capture" ] || { kill "$capture" 2>/dev/null; wait "$capture" 2>/dev/null; }
 rm -f "$lock/input" "$lock/log"
 if [ "$clean" = 1 ] || [ "$confirmed" = 1 ]; then
  if [ -z "$job" ] || ! kill -0 "$job" 2>/dev/null; then rmdir "$lock"; fi
 fi
 if [ "$released" = 1 ]; then echo TARGET_DISCONNECT_OBSERVED >&2
 elif [ "$confirmed" = 1 ]; then echo TARGET_RELEASE_UNVERIFIED >&2
 else echo TARGET_CONNECTION_NOT_CONFIRMED >&2; fi
}
trap cleanup EXIT
trap 'exit 2' HUP INT TERM
mkfifo "$lock/input" || exit 1
: > "$lock/log"
timeout 12 logcat -v threadtime -T 1 -s blink </dev/null > "$lock/log" 2>/dev/null & capture=$!
sleep 0.5
baseline=$(wc -l < "$lock/log")
nc -U "$sock" < "$lock/input" 2>/dev/null & job=$!
exec 4>"$lock/input"
opened=1
printf %s "$mac" >&4 || exit 1
confirmed=0
for t in $(seq 1 12); do
 if tail -n +$((baseline+1)) "$lock/log" | awk '/spp_socket_on_data.*connect succeed.*142B2FD95496/{a=1} a && /on_spp_connected 142B2FD95496/{b=1} /spp_socket_on_data.*spp Connected 142B2FD95496: id\(0x0[5-8]\)/{b=1} END{exit !b}'; then confirmed=1; break; fi
 kill -0 "$job" 2>/dev/null || break
 sleep 0.5
done
kill "$capture" 2>/dev/null; wait "$capture" 2>/dev/null; capture=
[ "$confirmed" = 1 ] || { echo NO_TARGET_CONFIRMATION >&2; exit 1; }
sleep 0.7
echo TARGET_READY >&2
phase=0
while IFS= read -r -t 10 cmd; do
 case "$cmd" in
 STOP) clean=1; exit 0 ;;
 INIT) [ "$phase" = 0 ] || exit 1
       printf '\254\000\000\004\000\000\157\037' >&4 || exit 1
       phase=1 ;;
 INFO) [ "$phase" = 1 ] || exit 1
       printf '\157\000\000\003\003\000\165' >&4 || exit 1
       phase=2 ;;
 LIVE) [ "$phase" = 2 ] || exit 1
       [ "$(getprop init.svc.blink)" = running ] || exit 1
       kill -0 "$job" 2>/dev/null || exit 1
       printf '\157\000\000\021\024\016\370\357\017\017\017\001\040\004\301\001\100\001\360\011\327' >&4 || exit 1 ;;
 *) exit 1 ;;
 esac
done
echo CONTROL_EOF_OR_TIMEOUT >&2
exit 1
