echo "UID=$(id -u)"
[ "$(id -u)" = 0 ] || exit 1
mac=142B2FD95496; sock=/dev/socket/goc_spp
[ "$(getprop init.svc.blink)" = running ] && [ -S "$sock" ] || { echo NO_GOC_SOCKET; exit 1; }
[ "$(sha256sum /system/bin/blink | cut -d ' ' -f 1)" = 3c5d996500a560fd3301f62728b8d0b2ea87e2ba3852bd285f495607575c8d7a ] || { echo DIFFERENT_BLINK; exit 1; }
boot=$(cat /proc/sys/kernel/random/boot_id); [ -n "$boot" ] || exit 1
lock=/data/local/tmp/fyt-remote-$boot
# Diagnostics share the streaming guard; never overlap a running monitor.
command -v flock >/dev/null 2>&1 || { echo LOCAL_GUARD_ERROR; exit 1; }
(umask 077; : >> "$lock.guard") || exit 1
exec 9>>"$lock.guard" || exit 1
flock -n 0 <&9 || { echo TEST_ALREADY_RUNNING; exit 1; }
(umask 077; mkdir "$lock") || { echo TEST_ALREADY_RUNNING_OR_PREVIOUS_FAILED; exit 1; }
capture=; job=; producer=; passed=0
cleanup(){
 [ -z "$producer" ] || { kill "$producer" 2>/dev/null; wait "$producer" 2>/dev/null; }
 [ -z "$job" ] || { kill "$job" 2>/dev/null; wait "$job" 2>/dev/null; }
 [ -z "$capture" ] || { kill "$capture" 2>/dev/null; wait "$capture" 2>/dev/null; }
 rm -f "$lock/rx" "$lock/log" "$lock/tx" "$lock/err" "$lock/input"
 if [ "$passed" = 1 ]; then rmdir "$lock"; fi
 echo "BLINK=$(getprop init.svc.blink) CARPLAY=$(getprop init.svc.CarplayServer)"
 echo "PARKED_TEST_OK=$passed REMOTE_RELEASE_NOT_PROVEN"
}
trap cleanup EXIT
trap 'exit 2' HUP INT TERM
rx="$lock/rx"; logs="$lock/log"; tx="$lock/tx"; err="$lock/err"
frames(){ od -An -v -tu1 "$rx" | awk '{for(i=1;i<=NF;i++)b[++n]=$i} END{p=1;while(p+3<=n){l=b[p+2]*256+b[p+3]+4;if(b[p]!=111 || b[p+1]!=0 || l<6 || l>4096){p++;continue}if(p+l-1>n)break;s=0;for(i=p;i<p+l-1;i++)s+=b[i];if(s%256==b[p+l-1]){printf "FRAME cmd=%02X len=%d CHECKSUM_OK hex=",b[p+4],l;for(i=p;i<p+l;i++)printf "%02X",b[i];printf "\n";p+=l}else p++}}'; }
init(){ printf '\254\000\000\004\000\000\157\037'; }
live(){ printf '\157\000\000\021\024\016\370\357\017\017\017\001\040\004\301\001\100\001\360\011\327'; }
await_count(){ pat=$1; want=$2; for t in $(seq 1 35); do cnt=$(frames | grep -c "$pat"); [ "$cnt" -ge "$want" ] && return 0; sleep 0.12; done; return 1; }
exec 3>&1
fifo="$lock/input"
mkfifo "$fifo" || exit 1
for round in 1; do
 : > "$rx"; : > "$logs"; : > "$tx"; : > "$err"
 timeout 70 logcat -v threadtime -T 1 -s blink > "$logs" 2>&1 & capture=$!
 sleep 0.5
 baseline=$(wc -l < "$logs")
 (
  printf %s "$mac"
  ok=0
  for t in $(seq 1 12); do
   if tail -n +$((baseline+1)) "$logs" | awk '/spp_socket_on_data.*connect succeed.*142B2FD95496/{a=1} a && /on_spp_connected 142B2FD95496/{b=1} /spp_socket_on_data.*spp Connected 142B2FD95496: id\(0x0[5-8]\)/{b=1} END{exit !b}'; then ok=1;break;fi
   sleep 0.5
  done
  [ "$ok" = 1 ] || { echo NO_TARGET_CONFIRMATION >> "$tx"; exit; }
  echo TARGET_CONFIRMED >> "$tx"; sleep 0.7
  init; await_count '^FRAME cmd=80 len=44' 1 || { echo INIT_FAILED >> "$tx";exit; }
  echo INIT_OK >> "$tx"
  printf '\157\000\000\003\003\000\165'
  await_count '^FRAME cmd=83 ' 1 || { echo INFO_FAILED >> "$tx";exit; }
  echo INFO_OK >> "$tx"
  for i in $(seq 1 40); do
   live; await_count '^FRAME cmd=94 len=109' "$i" || { echo "LIVE_FAILED=$i" >> "$tx";exit; }
   echo "LIVE_OK $i uptime=$(cut -d ' ' -f1 /proc/uptime)" >&3
   frames | grep '^FRAME cmd=94 len=109' | sed -n "${i}p" >&3
   sleep 0.6
  done
  echo SESSION_OK >> "$tx"
 ) > "$fifo" & producer=$!
 nc -U "$sock" < "$fifo" > "$rx" 2> "$err" & job=$!
 # Watch the actual owned socket process; do not wait for a 65s timeout after success.
 for t in $(seq 1 325); do
  grep -qx SESSION_OK "$tx" && break
  kill -0 "$job" 2>/dev/null || break
  kill -0 "$producer" 2>/dev/null || break
  sleep 0.2
 done
 kill "$producer" 2>/dev/null; wait "$producer" 2>/dev/null; producer=
 kill "$job" 2>/dev/null; wait "$job"; echo "SESSION_EXIT=$?"; job=
 echo LOCAL_SOCKET_PROCESS_EXITED=1
 sleep 2
 # Keep only target-related disconnect observations. Do not infer remote release.
 tail -n +$((baseline+1)) "$logs" | grep -i "$mac" | grep -i "disconnect" | tail -n 5 | sed "s/^/TARGET_DISCONNECT_LOG /"
 kill "$capture" 2>/dev/null; wait "$capture" 2>/dev/null; capture=
 cat "$tx"
 echo "RX_BYTES=$(wc -c < "$rx")"
 grep -qx SESSION_OK "$tx" || { echo "SESSION_""$round""_FAILED; STOP_NO_RETRY"; exit 1; }
 sleep 1
done
passed=1
