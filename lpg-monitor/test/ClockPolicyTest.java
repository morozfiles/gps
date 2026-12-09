package ua.stag.lpgmonitor;
public final class ClockPolicyTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  long t=1800000000000L;
  check(ClockPolicy.estimate(4,4,15000,10000,t)==t+5000);
  check(ClockPolicy.estimate(5,4,15000,10000,t)==-1);
  check(ClockPolicy.estimate(-1,-1,15000,10000,t)==-1);
  check(ClockPolicy.estimate(4,4,9000,10000,t)==-1);
  check(ClockPolicy.estimate(4,4,10000+ClockPolicy.MAX_ANCHOR_AGE+1,10000,t)==-1);
  check(!ClockPolicy.needsCorrection(t,t+1000));
  check(ClockPolicy.needsCorrection(t,t+3600000));
  check(ClockPolicy.needsCorrection(0,t));
  check(!ClockPolicy.needsCorrection(t,-1));
  check(ClockPolicy.ukraineZone("Europe/Kyiv")&&ClockPolicy.ukraineZone("Europe/Kiev"));
  check(!ClockPolicy.ukraineZone("Europe/Moscow"));
  check(ClockPolicy.safeZone("Europe/Kyiv")&&!ClockPolicy.safeZone("Europe/Kyiv; cmd")&&!ClockPolicy.safeZone("../bad"));
  System.out.println("PASS: network time anchor, reboot isolation, drift correction and safe timezone");
 }
}
