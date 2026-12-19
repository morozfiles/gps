package ua.stag.lpgmonitor;
/** Bounded recovery; never turn a manually stopped session back on. */
final class ResumePolicy {
 static final long UPDATE_SETTLE_MS=12000;
 static boolean resumeAfterUpdate(boolean wanted,int previousBoot,int nowBoot,boolean bootAuto){
  return wanted&&(previousBoot<0||nowBoot<0||previousBoot==nowBoot||bootAuto);
 }
 static long settleUntil(long now,long saved){
  return saved>now&&saved-now<=UPDATE_SETTLE_MS?saved:0;
 }
 static boolean localClosed(boolean exited,boolean dataAlive,boolean statusAlive){
  return exited&&!dataAlive&&!statusAlive;
 }
 static final int MAX_FAILURES=4;
 static final long WAKE_SETTLE_MS=8000,COOLDOWN_MS=5000,UNVERIFIED_RELEASE_COOLDOWN_MS=60000,CLEANUP_WAKE_MS=25000;
 static boolean hardBlock(boolean localExit,String release,String reason){return !localExit||"TARGET_RELEASE_UNVERIFIED".equals(release)||reason.contains("SESSION_LOCKED")||reason.contains("DIFFERENT_BLINK");}
 // A lost remote acknowledgement (e.g. ignition switched off) does
 // not prohibit future same-target attempts once the local bridge exited.
 // Repeat after a cooldown, without touching the shared Bluetooth service.
 static boolean mayProbe(boolean localExit,String release,String reason,boolean used){
  return localExit&&"TARGET_RELEASE_UNVERIFIED".equals(release)
    &&!reason.contains("SESSION_LOCKED")&&!reason.contains("DIFFERENT_BLINK");
 }
 // SESSION_LOCKED is an admission refusal before opening the socket.
 // Rechecking the existing exclusive guard is safe only after the local
 // attempted bridge has exited and no unverified target release exists.
 // Never remove the lock, bypass the guard or reset the Bluetooth service.
 static boolean mayRecheckLock(boolean localExit,String release,String reason){
  return localExit&&"".equals(release)&&reason.contains("SESSION_LOCKED")
    &&!reason.contains("DIFFERENT_BLINK")&&!reason.contains("LOCAL_LOCK_REMOVE_FAILED");
 }
 static boolean shouldRun(boolean requested,boolean interactive){return requested&&interactive;}
 static boolean slept(long before,long after){return before>=0&&after-before>=1500;}
 static long delay(int failures){return COOLDOWN_MS;}
 static long remainingSeconds(long deadline,long now){return deadline>now?1+(deadline-now-1)/1000:0;}
 static boolean retry(int failures,boolean blocked){return !blocked&&failures<MAX_FAILURES;}
}
