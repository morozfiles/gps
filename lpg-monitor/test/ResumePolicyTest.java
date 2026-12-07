package ua.stag.lpgmonitor;
public final class ResumePolicyTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  check(ResumePolicy.shouldRun(true,true));check(!ResumePolicy.shouldRun(false,true));check(!ResumePolicy.shouldRun(true,false));
  check(!ResumePolicy.slept(0,100));check(ResumePolicy.slept(500,2500));
  check(ResumePolicy.retry(1,false));check(!ResumePolicy.retry(4,false));check(!ResumePolicy.retry(0,true));
  check(ResumePolicy.delay(1)==4000&&ResumePolicy.delay(9)==30000);
  TripFuel t=new TripFuel();t.add(1,100,10,0,0,true);t.add(2,100,10,10,0,true);t.discontinuity();t.add(3,100,10,30,0,true);
  check(t.metres==10&&t.exposure==100&&t.uncovered==1);
  t.add(4,100,10,40,0,true);check(t.metres==20&&t.exposure==200);
  System.out.println("PASS: requested state, suspend clock, bounded retries, no integration across reconnect");
 }
}
