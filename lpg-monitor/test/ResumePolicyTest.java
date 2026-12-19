package ua.stag.lpgmonitor;
public final class ResumePolicyTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  check(ResumePolicy.resumeAfterUpdate(true,7,7,false));
  check(!ResumePolicy.resumeAfterUpdate(false,7,7,true));
  check(!ResumePolicy.resumeAfterUpdate(true,7,8,false));
  check(ResumePolicy.resumeAfterUpdate(true,7,8,true));
  check(ResumePolicy.resumeAfterUpdate(true,-1,-1,false));
  check(ResumePolicy.settleUntil(1000,13000)==13000);
  check(ResumePolicy.settleUntil(13000,13000)==0);
  check(ResumePolicy.settleUntil(1000,2000000)==0);
  check(!ResumePolicy.localClosed(false,false,false));
  check(!ResumePolicy.localClosed(true,true,false));
  check(!ResumePolicy.localClosed(true,false,true));
  check(ResumePolicy.localClosed(true,false,false));
  check(ResumePolicy.shouldRun(true,true));check(!ResumePolicy.shouldRun(false,true));check(!ResumePolicy.shouldRun(true,false));
  check(!ResumePolicy.slept(0,100));check(ResumePolicy.slept(500,2500));
  check(ResumePolicy.retry(1,false));check(!ResumePolicy.retry(4,false));check(!ResumePolicy.retry(0,true));
  check(ResumePolicy.delay(1)==5000&&ResumePolicy.delay(9)==5000);
  check(!ResumePolicy.hardBlock(true,"TARGET_CONNECTION_NOT_CONFIRMED","NO_TARGET_CONFIRMATION"));
  check(!ResumePolicy.hardBlock(true,"TARGET_RELEASE_UNKNOWN","NO_GOC_SOCKET"));
  check(ResumePolicy.hardBlock(true,"TARGET_RELEASE_UNVERIFIED","lost"));
  check(ResumePolicy.hardBlock(true,"TARGET_RELEASE_UNKNOWN","SESSION_LOCKED"));
  check(ResumePolicy.hardBlock(false,"TARGET_DISCONNECT_OBSERVED","lost"));
  check(ResumePolicy.mayProbe(true,"TARGET_RELEASE_UNVERIFIED","Нет ответа STAG",false));
  for(int attempt=0;attempt<100;attempt++)check(ResumePolicy.mayProbe(true,"TARGET_RELEASE_UNVERIFIED","Нет ответа STAG",true));
  check(!ResumePolicy.mayProbe(false,"TARGET_RELEASE_UNVERIFIED","Нет ответа STAG",false));
  check(!ResumePolicy.mayProbe(true,"TARGET_RELEASE_UNVERIFIED","Нет ответа STAG SESSION_LOCKED",false));
  check(!ResumePolicy.mayProbe(true,"TARGET_RELEASE_UNVERIFIED","Нет ответа STAG DIFFERENT_BLINK",false));
  check(ResumePolicy.mayProbe(true,"TARGET_RELEASE_UNVERIFIED","Нет ответа STAG LOCAL_LOCK_REMOVE_FAILED",false));
  for(int attempt=0;attempt<100;attempt++)check(ResumePolicy.mayRecheckLock(true,"","SESSION_LOCKED"));
  check(!ResumePolicy.mayRecheckLock(false,"","SESSION_LOCKED"));
  check(!ResumePolicy.mayRecheckLock(true,"TARGET_RELEASE_UNVERIFIED","SESSION_LOCKED"));
  check(!ResumePolicy.mayRecheckLock(true,"","SESSION_LOCKED DIFFERENT_BLINK"));
  check(!ResumePolicy.mayRecheckLock(true,"","SESSION_LOCKED LOCAL_LOCK_REMOVE_FAILED"));
  check(!ResumePolicy.mayRecheckLock(true,"","NO_GOC_SOCKET"));
  check(ResumePolicy.WAKE_SETTLE_MS==8000&&ResumePolicy.COOLDOWN_MS==5000&&ResumePolicy.UNVERIFIED_RELEASE_COOLDOWN_MS==60000&&ResumePolicy.CLEANUP_WAKE_MS==25000);
  check(ResumePolicy.remainingSeconds(6000,1000)==5);
  check(ResumePolicy.remainingSeconds(6000,1001)==5);
  check(ResumePolicy.remainingSeconds(6000,2000)==4);
  check(ResumePolicy.remainingSeconds(6000,5999)==1);
  check(ResumePolicy.remainingSeconds(6000,6000)==0);
  TripFuel t=new TripFuel();t.add(1,100,10,0,0,true);t.add(2,100,10,10,0,true);t.discontinuity();t.add(3,100,10,30,0,true);
  check(t.metres==10&&t.exposure==100&&t.uncovered==1);
  t.add(4,100,10,40,0,true);check(t.metres==20&&t.exposure==200);
  System.out.println("PASS: requested state, suspend clock, bounded retries, no integration across reconnect");
 }
}
