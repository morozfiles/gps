package ua.stag.lpgmonitor;
/** Bounded recovery; never turn a manually stopped session back on. */
final class ResumePolicy {
 static final int MAX_FAILURES=4;
 static final long WAKE_SETTLE_MS=8000,COOLDOWN_MS=5000,UNVERIFIED_RELEASE_COOLDOWN_MS=60000,CLEANUP_WAKE_MS=25000;
 static boolean hardBlock(boolean localExit,String release,String reason){return !localExit||"TARGET_RELEASE_UNVERIFIED".equals(release)||reason.contains("SESSION_LOCKED")||reason.contains("DIFFERENT_BLINK");}
 // A missing remote acknowledgement is not a verified local process leak.
 // Permit one same-target, read-only probe per wake after a cooldown, never
 // bypass a live/unknown local bridge, a foreign lock or a firmware mismatch.
 static boolean mayProbe(boolean localExit,String release,String reason,boolean used){return !used&&localExit&&"TARGET_RELEASE_UNVERIFIED".equals(release)&&reason.contains("Нет ответа STAG")&&!reason.contains("SESSION_LOCKED")&&!reason.contains("DIFFERENT_BLINK")&&!reason.contains("LOCAL_LOCK_REMOVE_FAILED");}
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
