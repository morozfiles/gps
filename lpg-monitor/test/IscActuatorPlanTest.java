package ua.stag.lpgmonitor;
import java.util.*;
public final class IscActuatorPlanTest {
 static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
 static String a0(int v){return String.format(Locale.ROOT,"486B00E0%02X%02X",v,(0x93+v)&255);}
 static String rpm(double n){int v=(int)(n*4);return String.format(Locale.ROOT,"486B00410C%04X%02X",v,(0x48+0x6b+0x41+0x0c+(v>>8)+(v&255))&255);}
 static final String PETROL="STAG age=320ms БЕНЗИН • 750", GAS="STAG age=320ms ГАЗ • 750", NO_STAG="STAG no fresh sample";
 static final class Sim {
  FuelDiagnosticPlan p=new FuelDiagnosticPlan(IscActuatorPlan.MODE);
  boolean active=false,wrongId=false,badC3=false,badF3=false,stuck=false,neverFixed=false;
  int speed=0,temp=125,sw=0xe8,enters=0,exits=0,position=29,target=29;
  double engine=750;
  String stag=PETROL;
  long now=0;
  Sim(){p.iscManual(IscActuatorPlan.PARK|IscActuatorPlan.LOADS);}
  String answer(String c){
   switch(c){
    case "A0EC":return a0(wrongId?0x42:0x41);
    case "A0ED":return a0(0x80);
    case "A0EE":return a0(0x57);
    case "A0EF":return a0(0x30);
    case "A0C3":enters++;active=true;return badC3?"NO DATA":a0(0);
    case "A0F3":exits++;if(!badF3&&!stuck)active=false;return badF3?"NO DATA":a0(0);
    case "A02F":return a0(speed);
    case "010C":return rpm(engine);
    case "A010":return a0(temp);
    case "A002":return a0(sw);
    case "A000":return a0(0x20); // unverified switch not treated as AC clutch
    case "A022":return a0(active&&!neverFixed?4:0);
    case "A016":return a0(active?8:position);
    case "A025":return a0(active?8:target);
    case "0100":return "4100FFFFFFFF";
    default:check(c.startsWith("AT"),"Unhandled command "+c);return "OK";
   }
  }
  IscActuatorPlan.Snapshot snap(){return p.iscSnapshot(now);}
  void step(){
   String c=p.command();if(c==null)return;
   check(c.startsWith("AT")||Arrays.asList("0100","010C","A0EC","A0ED","A0EE","A0EF","A0C3","A0F3","A02F","A010","A002","A000","A022","A016","A025").contains(c),"Unexpected request "+c);
   if(c.equals("A0C3")&&!p.iscPrepareEnter(now,stag))return;
   p.beforeSend(c,now);p.accept(c,answer(c),now,stag);now+=500+p.nextDelayMillis();
  }
  void steps(int n){for(int i=0;i<n&&!p.done();i++)step();}
  void untilReady(){for(int i=0;i<200&&!snap().ready&&!p.done();i++)step();check(snap().ready,"Did not become ready: "+snap().status);}
  void activate(){untilReady();p.iscEnter();for(int i=0;i<150&&!active&&!p.done();i++)step();check(active,"Did not activate");}
  void untilRelease(){for(int i=0;i<1000&&!p.releaseVerified()&&!p.done();i++)step();check(p.releaseVerified(),"Did not release: "+snap().status);}
  void finish(){p.requestStop("close");for(int i=0;i<150&&!p.done();i++)step();check(p.done(),"Did not complete");}
 }
 public static void main(String[] args){
  check(IscActuatorPlan.rpm(rpm(748.25))==748.25,"RPM precision");
  check(Double.isNaN(IscActuatorPlan.rpm("410C0BB8")),"Header required");
  check(IscActuatorPlan.strictA0("A0EC","486B00E041D4")==0x41,"Actual ECU reply from user's journal");
  check(IscActuatorPlan.strictA0("A0C3",a0(0))==0,"A0 ACK");
  check(IscActuatorPlan.strictA0("A0C3","E000")==-1,"Header required");
  check(IscActuatorPlan.strictA0("A0C3","486B00E00092")==-1,"Checksum required");
  Sim s=new Sim();s.steps(80);check(s.enters==0&&s.snap().ready,"Opening is read-only");
  s.activate();s.steps(24);check(s.snap().confirmed&&s.snap().ok[9]&&s.enters==1,"Verified fixation");
  s.p.iscRelease();s.untilRelease();check(s.exits==1&&!s.p.releasePending()&&!s.p.done(),"Manual release stays in monitor");
  s.activate();s.untilRelease();check(s.enters==2&&s.exits==2,"Repeat activation and automatic release");s.finish();
  s=new Sim();s.wrongId=true;s.steps(70);s.p.iscEnter();s.steps(30);check(s.enters==0&&!s.snap().ok[0],"Wrong ID");
  s=new Sim();s.speed=1;s.steps(60);s.p.iscEnter();s.steps(25);check(s.enters==0&&!s.snap().ok[3],"Movement");
  s=new Sim();s.temp=131;s.steps(60);s.p.iscEnter();s.steps(25);check(s.enters==0&&!s.snap().ok[2],"Temperature");
  s.temp=128;s.untilReady();check(s.snap().ok[2],"Live recovery on temperature");
  s=new Sim();s.sw=0xC8;s.steps(60);s.p.iscEnter();s.steps(25);check(s.enters==0&&!s.snap().ok[5],"P/N");
  s=new Sim();s.sw=0x68;s.steps(60);s.p.iscEnter();s.steps(25);check(s.enters==0&&!s.snap().ok[4],"Throttle");
  s=new Sim();s.sw=0xF8;s.steps(60);s.p.iscEnter();s.steps(25);check(s.enters==0&&!s.snap().ok[6],"AC");
  s=new Sim();s.stag=NO_STAG;s.steps(60);s.p.iscEnter();s.steps(25);check(s.enters==0&&!s.snap().ok[7],"No automatic fuel confirmation");
  s.p.iscManual(7);s.untilReady();check(s.snap().ok[7]&&s.snap().value[7].contains("вручную"),"Explicit petrol fallback");
  s.stag=GAS;s.steps(16);s.p.iscEnter();s.steps(20);check(s.enters==0&&!s.snap().ok[7],"Fresh gas overrides manual");
  s=new Sim();s.p.iscManual(0);s.steps(60);s.p.iscEnter();s.steps(25);check(s.enters==0&&!s.snap().ready,"No manual parking/load confirmation");
  s=new Sim();s.engine=996;s.untilReady();check(!s.snap().ok[1],"Target RPM red, safe adjustment range allowed");
  s=new Sim();s.badC3=true;s.activate();s.untilRelease();check(s.enters==1&&s.exits==1,"Uncertain activation released");
  s=new Sim();s.activate();s.speed=2;s.untilRelease();check(s.exits==1,"Motion release");
  s=new Sim();s.activate();s.p.iscManual(0);s.untilRelease();check(s.exits==1,"Manual conditions removed");
  s=new Sim();s.activate();s.badF3=true;s.p.iscRelease();s.steps(15);check(s.exits==2&&s.p.releasePending()&&!s.p.releaseVerified()&&s.p.done(),"Unverified release");
  s=new Sim();s.activate();s.stuck=true;s.p.iscRelease();s.steps(30);check(s.exits==2&&s.p.releasePending()&&s.p.done(),"Stuck flag");
  s=new Sim();s.neverFixed=true;s.activate();s.untilRelease();check(s.exits==1&&!s.snap().confirmed,"Unconfirmed mode");
  s=new Sim();s.activate();s.p.transportLost("disconnect");check(s.p.releasePending()&&s.snap().confirmation.contains("НЕ ПОДТВЕРЖДЁН"),"Connection lost");
  s=new Sim();s.untilReady();s.p.iscEnter();s.p.iscRelease();s.steps(20);check(s.enters==0,"Cancel before C3");
  s=new Sim();s.untilReady();s.p.iscLearn();s.steps(1100);check(s.snap().learningDone&&s.enters==0,"10 minutes read-only learning");
  s=new Sim();s.activate();s.finish();check(s.p.releaseVerified()&&s.exits==1,"Closing active screen releases");
  System.out.println("IscActuatorPlanTest OK");
 }
}
