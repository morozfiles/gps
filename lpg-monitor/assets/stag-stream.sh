# Fixed local STAG reader bridge. stdin accepts only INIT/INFO/LIVE/STOP.
# stdout contains only bytes from the selected socket; status is on stderr.
[ "$(id -u)" = 0 ] || exit 1
mac=142B2FD95496; sock=/dev/socket/goc_spp
[ "$(getprop init.svc.blink)" = running ] && [ -S "$sock" ] || { echo NO_GOC_SOCKET >&2; exit 1; }
[ "$(sha256sum /system/bin/blink | cut -d ' ' -f 1)" = 3c5d996500a560fd3301f62728b8d0b2ea87e2ba3852bd285f495607575c8d7a ] || { echo DIFFERENT_BLINK >&2; exit 1; }
# FYT blink forks: parent and child share the same executable.
# Select the unique verified owner of the listening GOC SPP socket,
# not merely a process named blink. No serial port is opened here.
blink_listener_inode(){
 awk -v path="$sock" '$8==path && $4=="00010000" && $5=="0001" && $6=="01" {print $7}' /proc/net/unix
}
blink_has_listener(){
 for descriptor in /proc/"$1"/fd/*; do
  if [ "$(readlink "$descriptor" 2>/dev/null)" = "socket:[$2]" ]; then return 0; fi
 done
 return 1
}
blink_identity(){
 inode=$(blink_listener_inode)
 case "$inode" in ""|*[!0-9]*) echo BLINK_LISTENER_UNVERIFIED >&2; return 1;; esac
 candidates="$(getprop init.svc_debug_pid.blink) $(pidof blink 2>/dev/null)"
 found=
 for pid in $candidates; do
  case "$pid" in ""|*[!0-9]*) continue;; esac
  [ "$(readlink /proc/"$pid"/exe 2>/dev/null)" = /system/bin/blink ] || continue
  blink_has_listener "$pid" "$inode" || continue
  tick=$(awk '{print $22}' /proc/"$pid"/stat 2>/dev/null)
  case "$tick" in ""|*[!0-9]*) continue;; esac
  identity="$pid:$tick"
  if [ -n "$found" ] && [ "$found" != "$identity" ]; then echo BLINK_LISTENER_AMBIGUOUS >&2; return 1; fi
  found="$identity"
 done
 [ -n "$found" ] || { echo BLINK_LISTENER_OWNER_UNVERIFIED >&2; return 1; }
 [ "$(blink_listener_inode)" = "$inode" ] || { echo BLINK_LISTENER_CHANGED >&2; return 1; }
 printf "%s" "$found"
}
initial_blink=$(blink_identity) || exit 1
echo "RELEASE_EVENT BLINK_LISTENER_IDENTITY=$initial_blink" >&2
boot=$(cat /proc/sys/kernel/random/boot_id)
[ -n "$boot" ] || exit 1
lock=/data/local/tmp/fyt-remote-$boot
# A suspend or process death may leave our old mkdir guard on disk.
# Recover only a root-owned, known-format directory with no live owner
# and no process using its FIFO/log. Never touch blink, USB or foreign locks.
session_tick(){
 awk '{print $22}' "/proc/$1/stat" 2>/dev/null
}
session_owner_alive(){
 case "$1" in ""|*[!0-9]*) return 1;; esac
 case "$2" in ""|*[!0-9]*) return 1;; esac
 [ "$(session_tick "$1")" = "$2" ]
}
# A bridge from a previous app instance can survive Android process death.
# Only request graceful termination of our own recorded shell. Never kill
# blink, a generic nc/logcat process, or a process whose PID was reused.
session_owned_bridge(){
 candidate=$1; candidate_tick=$2
 [ "$candidate" != "$$" ] || return 1
 session_owner_alive "$candidate" "$candidate_tick" || return 1
 [ "$(awk '/^Uid:/{print $2}' "/proc/$candidate/status" 2>/dev/null)" = 0 ] || return 1
 case "$(cat "/proc/$candidate/comm" 2>/dev/null)" in sh|ash|bash|mksh) ;; *) return 1;; esac
 command_line=$(tr '\000' ' ' < "/proc/$candidate/cmdline" 2>/dev/null) || return 1
 case "$command_line" in
  *'# Fixed local STAG reader bridge. stdin accepts only INIT/INFO/LIVE/STOP.'*'mac=142B2FD95496; sock=/dev/socket/goc_spp'*) ;;
  *) return 1;;
 esac
 session_owner_alive "$candidate" "$candidate_tick"
}
session_request_old_stop(){
 [ -d "$lock" ] && [ ! -L "$lock" ] && [ -f "$lock/owner" ] &&
  [ ! -L "$lock/owner" ] || return 1
 [ "$(stat -c '%u:%a' "$lock" 2>/dev/null)" = "0:700" ] || return 1
 read -r stale_pid stale_tick stale_extra < "$lock/owner" || return 1
 [ -z "$stale_extra" ] || return 1
 session_owned_bridge "$stale_pid" "$stale_tick" || return 1
 # Confirm that the recorded owner did not change during inspection.
 read -r verify_pid verify_tick verify_extra < "$lock/owner" || return 1
 [ "$verify_pid:$verify_tick" = "$stale_pid:$stale_tick" ] &&
  [ -z "$verify_extra" ] || return 1
 session_owned_bridge "$stale_pid" "$stale_tick" || return 1
 # TERM invokes the existing targeted cleanup trap. Do not use KILL:
 # no new connection until the original guard has actually been released.
 kill -TERM "$stale_pid" 2>/dev/null || return 1
 echo "RELEASE_EVENT OLD_OWN_BRIDGE_STOP_REQUEST pid=$stale_pid tick=$stale_tick" >&2
}
# A leftover directory is not a lock. Only a live recorded owner or
# a real process holding the session FIFO can prevent opening a new socket.
# Run in the parent shell, not a command substitution. No command-line
# substring scan: that used to mistake our own launcher for a live session.
session_fifo_holder(){
 session_dir=$1
 [ -p "$session_dir/input" ] && [ ! -L "$session_dir/input" ] || return 1
 for process in /proc/[0-9]*; do
  holder_pid=${process##*/}
  [ "$holder_pid" != "$$" ] || continue
  holder_target=$(readlink "$process/fd/0" 2>/dev/null) || continue
  [ "$holder_target" = "$session_dir/input" ] || [ "$holder_target" = "$session_dir/input (deleted)" ] || continue
  # A surviving local nc is our socket client only when its exact command,
  # UID and FIFO all agree. Never signal blink or unrelated Bluetooth apps.
  holder_tick=$(session_tick "$holder_pid")
  holder_cmd=$(tr '\000' ' ' < "$process/cmdline" 2>/dev/null)
  case "$holder_cmd" in
   'nc -U /dev/socket/goc_spp '|' /system/bin/nc -U /dev/socket/goc_spp '|'/system/bin/nc -U /dev/socket/goc_spp '|'/system/bin/toybox nc -U /dev/socket/goc_spp '|'toybox nc -U /dev/socket/goc_spp ')
    if [ "$(awk '/^Uid:/{print $2}' "$process/status" 2>/dev/null)" = 0 ] &&
       session_owner_alive "$holder_pid" "$holder_tick" &&
       [ "$(readlink "$process/fd/0" 2>/dev/null)" = "$holder_target" ]; then
     kill -TERM "$holder_pid" 2>/dev/null &&
      echo "RELEASE_EVENT ORPHAN_LOCAL_SOCKET_STOP pid=$holder_pid" >&2
    fi;;
  esac
  echo "RELEASE_EVENT LIVE_FIFO_HOLDER pid=$holder_pid" >&2
  return 0
 done
 return 1
}
session_existing_busy(){
 existing_dir=$1
 [ -d "$existing_dir" ] && [ ! -L "$existing_dir" ] || return 1
 if [ -f "$existing_dir/owner" ] && [ ! -L "$existing_dir/owner" ]; then
  read -r existing_pid existing_tick existing_extra < "$existing_dir/owner" || true
  if [ -z "$existing_extra" ] && session_owner_alive "$existing_pid" "$existing_tick"; then
   # The recorded old shell is still alive. Request its normal cleanup.
   lock="$existing_dir"
   session_request_old_stop
   echo "RELEASE_EVENT LIVE_PREVIOUS_OWNER pid=$existing_pid" >&2
   return 0
  fi
 fi
 session_fifo_holder "$existing_dir"
}
# Android mksh marks descriptors opened by exec above 2 close-on-exec.
# Explicitly duplicate the already-open guard onto stdin for the flock
# subprocess; the shell retains the same open file description on fd 9.
session_flock(){
 flock "$1" 0 <&9
}
# One kernel-owned guard, shared with older versions. The file is never
# deleted; its presence does not mean it is locked. Working directories
# are private to each attempt, so a failed rmdir cannot prevent reconnect.
legacy="$lock"
# Keep the admission guard even while investigating legacy sessions.
if ! command -v flock >/dev/null 2>&1; then echo LOCAL_GUARD_ERROR >&2; exit 1; fi
(umask 077; : >> "$legacy.guard") || { echo LOCAL_GUARD_ERROR >&2; exit 1; }
exec 9>>"$legacy.guard" || { echo LOCAL_GUARD_ERROR >&2; exit 1; }
lock_error=$(session_flock -n 2>&1)
lock_result=$?
if [ "$lock_result" != 0 ]; then
 echo "RELEASE_EVENT FLOCK_EXIT=$lock_result $lock_error" >&2
 case "$lock_error" in
  *"Bad file descriptor"*|*"Invalid argument"*|*"Permission denied"*|*"Operation not supported"*|*usage:*|*Usage:*) echo LOCAL_GUARD_ERROR >&2;;
  *) echo SESSION_LOCKED_GUARD >&2;;
 esac
 exit 1
fi
can_recover=1
# The old fixed directory and abandoned per-session directories are never
# used as admission locks. Check only actual live owners/socket clients.
for previous in "$legacy" "$legacy".session.*; do
 if session_existing_busy "$previous"; then echo SESSION_LOCKED_LIVE_PROCESS >&2; exit 1; fi
done
lock=$(umask 077; mktemp -d "$legacy.session.XXXXXX") || { echo LOCAL_WORKDIR_ERROR >&2; exit 1; }
tick=$(session_tick "$$")
case "$tick" in ""|*[!0-9]*) rmdir "$lock"; echo LOCAL_WORKDIR_ERROR >&2; exit 1;; esac
printf '%s %s\n' "$$" "$tick" > "$lock/owner" || { rm -f "$lock/owner"; rmdir "$lock"; echo LOCAL_WORKDIR_ERROR >&2; exit 1; }
echo "RELEASE_EVENT LOCAL_GUARD_ACQUIRED pid=$$" >&2
job=; capture=; clean=0; opened=0; confirmed=0; closing=0; baseline=0
# Determine a still-owned target instance from this session's lifecycle events.
# The exact blink build uses SH + ASCII digit for one SPP instance.
# Empty SH disconnects ALL instances and is deliberately never emitted.
owner(){
 tail -n +$((baseline+1)) "$lock/log" | awk -v mac="$mac" '
 /spp_socket_on_data.*connect succeed/ {if(index($0,mac)) pending=1}
 /on_spp_connected spp_num=[0-9]/ {n=$0;sub(/^.*spp_num=/,"",n);sub(/[^0-9].*$/,"",n);pid=$3;tid=$4}
 /on_spp_connected [0-9A-Fa-f]+$/ {
  if(n!="" && pid==$3 && tid==$4 && n>=5 && n<=8){
   if(pending && index($0,mac)){slot=n;ownerpid=$3;pending=0}
   else if(n==slot){slot=""}
  } n=""
 }
 /spp_socket_on_data.*spp Connected .*id\(0x0[5-8]\)/ {
  k=$0;sub(/^.*id\(0x0/,"",k);sub(/\).*$/,"",k)
  if(index($0,mac)){slot=k;ownerpid=$3;pending=0}
  else if(k==slot){slot=""}
 }
 /on_spp_disconnected start spp_num\([0-9]+\) addr\(/ {
  k=$0;sub(/^.*spp_num\(/,"",k);sub(/\).*$/,"",k)
  if(k==slot)slot=""
 }
 END{if(slot~/^[5-8]$/ && ownerpid~/^[0-9]+$/)print slot,ownerpid}'
}
target_disconnected(){
 [ -n "$capture" ] && [ -f "$lock/log" ] || return 1
 [ -z "$(owner)" ] || return 1
 tail -n +$((baseline+1)) "$lock/log" | awk -v mac="$mac" -v pid="${initial_blink%%:*}" '$3==pid && /on_spp_disconnected start spp_num/ && index($0,mac){yes=1} END{exit !yes}'
}
cleanup(){
 [ "$closing" = 0 ] || return
 closing=1
 # Android can remove the APK process (and stderr reader) during replacement.
 # Keep cleanup alive until the owned socket and guard have been released.
 trap '' HUP INT TERM PIPE
 released=0; sent=0; slot=; ownerpid=
 current_blink=$(blink_identity)
 if [ -n "$current_blink" ] && [ "$current_blink" != "$initial_blink" ]; then
  released=1; echo "RELEASE_EVENT BLINK_INSTANCE_CHANGED" >&2
 fi
 if [ "$confirmed" = 1 ] && [ "$released" = 0 ]; then
  # Read even if logcat exited during suspend; require the session PID/MAC.
  if target_disconnected; then
   released=1; echo "RELEASE_EVENT TARGET_ALREADY_DISCONNECTED" >&2
  fi
 fi
 # Request targeted disconnect while the original socket is still held.
 # The lifecycle capture must still be alive and the original blink PID unchanged.
 if [ "$confirmed" = 1 ] && [ "$released" = 0 ] && [ -n "$capture" ] && kill -0 "$capture" 2>/dev/null; then
  set -- $(owner)
  if [ "$#" = 2 ]; then slot=$1; ownerpid=$2; fi
  case "$slot" in
   5|6|7|8)
    if [ "$(blink_identity)" = "$initial_blink" ] && [ "${initial_blink%%:*}" = "$ownerpid" ] &&
       [ "$(cat /proc/"$ownerpid"/comm 2>/dev/null)" = blink ] &&
       [ "$(readlink /proc/"$ownerpid"/exe 2>/dev/null)" = /system/bin/blink ] &&
       [ "$(getprop init.svc.blink)" = running ] &&
       [ "$(sha256sum /system/bin/blink | cut -d ' ' -f 1)" = 3c5d996500a560fd3301f62728b8d0b2ea87e2ba3852bd285f495607575c8d7a ] &&
       [ -c /dev/BT_serial ]; then
     mark=$(wc -l < "$lock/log")
     echo "RELEASE_EVENT TARGET_SLOT=$slot BLINK_PID=$ownerpid" >&2
     # One write, no reads or terminal setting changes on this shared command port.
     if timeout 2 sh -c 'printf "AT-SH%s\r" "$1" > /dev/BT_serial' sh "$slot" 4>&-; then
      sent=1; echo "RELEASE_EVENT TARGET_SH_SENT slot=$slot" >&2
      for t in $(seq 1 24); do
       if tail -n +$((mark+1)) "$lock/log" | awk -v mac="$mac" -v slot="$slot" -v pid="$ownerpid" '$3==pid && /on_spp_disconnected start spp_num/ && index($0,"spp_num(" slot ")") && index($0,mac){yes=1} END{exit !yes}'; then released=1; break; fi
       sleep 0.25
      done
      tail -n +$((mark+1)) "$lock/log" | grep -E 'ON_BLINK_SPP_DISCONNECT|Disconnecting SPP|SPP_DISCONNECT_IND|on_spp_disconnected' | tail -n 12 | while IFS= read -r line; do printf 'RELEASE_EVENT %s\n' "$line" >&2; done
     else echo "RELEASE_EVENT TARGET_SH_WRITE_FAILED" >&2; fi
    else echo "RELEASE_EVENT TARGET_SH_GUARD_FAILED" >&2; fi ;;
   *) echo "RELEASE_EVENT TARGET_SLOT_UNVERIFIED" >&2 ;;
  esac
 fi
 if [ "$opened" = 1 ]; then exec 4>&-; fi
 if [ -n "$job" ]; then
  for t in $(seq 1 5); do kill -0 "$job" 2>/dev/null || break; sleep 0.2; done
  if kill -0 "$job" 2>/dev/null; then kill "$job" 2>/dev/null; fi
  for t in $(seq 1 5); do kill -0 "$job" 2>/dev/null || break; sleep 0.2; done
  if kill -0 "$job" 2>/dev/null; then kill -KILL "$job" 2>/dev/null; fi
  wait "$job" 2>/dev/null
 fi
 echo LOCAL_CLOSE_DONE >&2
 # A remote disconnect indication can arrive only after local socket EOF.
 if [ "$confirmed" = 1 ] && [ "$released" = 0 ]; then
  for t in $(seq 1 12); do
   if target_disconnected; then released=1; echo "RELEASE_EVENT TARGET_DISCONNECTED_AFTER_CLOSE" >&2; break; fi
   sleep 0.25
  done
 fi
 [ -z "$capture" ] || { kill "$capture" 2>/dev/null; wait "$capture" 2>/dev/null; }
 rm -f "$lock/input" "$lock/log" "$lock/owner"
 # This directory was created exclusively by this invocation. Never
 # remove an existing/foreign lock on entry. Release our local lock only
 # after our own socket process has exited, even for failed handshakes.
 if [ -z "$job" ] || ! kill -0 "$job" 2>/dev/null; then rmdir "$lock" || echo 'RELEASE_EVENT WORKDIR_CLEANUP_FAILED' >&2; fi
 # Release our guard explicitly after local teardown, not just on shell exit.
 if [ "$can_recover" = 1 ]; then
  session_flock -u || echo "RELEASE_EVENT GUARD_UNLOCK_FAILED" >&2
  exec 9>&-
 fi
 if [ "$released" = 1 ]; then echo TARGET_DISCONNECT_OBSERVED >&2
 elif [ "$confirmed" = 1 ]; then echo TARGET_RELEASE_UNVERIFIED >&2
 else echo TARGET_CONNECTION_NOT_CONFIRMED >&2; fi
}
trap cleanup EXIT
trap 'exit 2' HUP INT TERM PIPE
mkfifo "$lock/input" || exit 1
: > "$lock/log"
logcat -v threadtime -T 1 -e 'spp_socket_on_data.*(connect succeed|spp Connected)|on_spp_connected|on_spp_disconnected|ON_BLINK_SPP_DISCONNECT|Disconnecting SPP|SPP_DISCONNECT_IND' -s blink </dev/null > "$lock/log" 2>/dev/null 9>&- & capture=$!
sleep 0.5
baseline=$(wc -l < "$lock/log")
nc -U "$sock" < "$lock/input" 2>/dev/null 9>&- & job=$!
exec 4<>"$lock/input"
opened=1
echo TARGET_CONNECTING >&2
printf %s "$mac" >&4 || exit 1
confirmed=0
for t in $(seq 1 12); do
 if tail -n +$((baseline+1)) "$lock/log" | awk '/spp_socket_on_data.*connect succeed.*142B2FD95496/{a=1} a && /on_spp_connected 142B2FD95496/{b=1} /spp_socket_on_data.*spp Connected 142B2FD95496: id\(0x0[5-8]\)/{b=1} END{exit !b}'; then confirmed=1; break; fi
 kill -0 "$job" 2>/dev/null || break
 sleep 0.5
done
[ "$confirmed" = 1 ] || { echo NO_TARGET_CONFIRMATION >&2; exit 1; }
sleep 1.5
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
# No Java control channel remains to collect status after an APK replacement.
exec 2>/dev/null
exit 1
