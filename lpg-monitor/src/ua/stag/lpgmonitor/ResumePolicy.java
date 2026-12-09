package ua.stag.lpgmonitor;
/** Bounded recovery; never turn a manually stopped session back on. */
final class ResumePolicy {
 static final int MAX_FAILURES=4;
 static final long WAKE_SETTLE_MS=8000,COOLDOWN_MS=60000,CLEANUP_WAKE_MS=25000;
 static boolean hardBlock(boolean localExit,String release,String reason){return !localExit||"TARGET_RELEASE_UNVERIFIED".equals(release)||reason.contains("SESSION_LOCKED")||reason.contains("DIFFERENT_BLINK");}
 static boolean shouldRun(boolean requested,boolean interactive){return requested&&interactive;}
 static boolean slept(long before,long after){return before>=0&&after-before>=1500;}
 static long delay(int failures){return Math.min(30000L,2000L*(1L<<Math.min(4,Math.max(0,failures))));}
 static boolean retry(int failures,boolean blocked){return !blocked&&failures<MAX_FAILURES;}
}
