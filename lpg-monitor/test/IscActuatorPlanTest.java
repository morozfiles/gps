package ua.stag.lpgmonitor;
import java.util.*;
public final class IscActuatorPlanTest {
 static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
 static String a0(int v){return String.format(Locale.ROOT,"486B00E0%02X%02X",v,(0x93+v)&255);}
 static String rpm(double n){int v=(int)(n*4);return String.format(Locale.ROOT,"486B00410C%04X%02X",v,(0x48+0x6b+0x41+0x0c+(v>>8)+(v&255))&255);}
 static final String PETROL="STAG age=320ms БЕНЗИН • 750";
 static final class Sim {
  FuelDiagnosticPlan p=new FuelDiagnosticPlan(IscActuatorPlan.MODE);
  boolean active=false,wrongId=false,badC3=false,badF3=false,stuck=false,neverFixed=false;
  int speed=0,temp=125,sw=0xe8,clutch=0,enters=0,exits=0;
  double engine=750;
  String stag=PETROL;
  long now=0;
  String answer(String c){
   switch(c){
    case "A0EC":return a0(wrongId?0x31:0x30);
    case "A0ED":return a0(0x57);
    case "A0EE":return a0(0x80);
    case "A0EF":return a0(0x41);
    case "A0C3":enters++;active=true;return badC3?"NO DATA":a0(0);
    case "A0F3":exits++;if(!badF3&&!stuck)active=false;return badF3?"NO DATA":a0(0);
    case "A02F":return a0(speed);
    case "010C":return rpm(engine);
    case "A010":return a0(temp);
    case "A002":return a0(sw);
    case "A000":return a0(clutch);
    case "A022":return a0(active&&!neverFixed?4:0);
    case "A016":case "A025":return a0(active?8:29);
    case "0100":return "4100FFFFFFFF";
    default:check(c.startsWith("AT"),"Unhandled command "+c);return "OK";
   }
  }
  void step(){
   String c=p.command();if(c==null)return;
   check(c.startsWith("AT")||Arrays.asList("0100","010C","A0EC","A0ED","A0EE","A0EF","A0C3","A0F3","A02F","A010","A002","A000","A022","A016","A025").contains(c),"Unexpected request "+c);
   p.beforeSend(c,now);p.accept(c,answer(c),now,stag);now+=500+p.nextDelayMillis();
  }
  void untilActive(){for(int i=0;i<150&&!active&&!p.done();i++)step();check(active,"Did not activate");}
  void finish(){for(int i=0;i<1000&&!p.done();i++)step();check(p.done(),"Did not complete");}
 }
 public static void main(String[] args){
  check(IscActuatorPlan.rpm(rpm(748.25))==748.25,"RPM precision");
  check(Double.isNaN(IscActuatorPlan.rpm("410C0BB8")),"Header required");
  check(IscActuatorPlan.strictA0("A0C3",a0(0))==0,"A0 ACK");
  check(IscActuatorPlan.strictA0("A0C3","E000")==-1,"Header required");
  check(IscActuatorPlan.strictA0("A0C3","486B00E00092")==-1,"Checksum required");
  Sim s=new Sim();s.finish();
  check(s.enters==1&&s.exits==1&&s.p.releaseVerified()&&!s.p.releasePending()&&s.p.failure().isEmpty()&&s.p.summary().contains("Фиксация РХХ наблюдалась"),"Auto release");
  s=new Sim();s.wrongId=true;s.finish();check(s.enters==0&&s.exits==0,"Wrong ID");
  s=new Sim();s.speed=1;s.finish();check(s.enters==0,"Movement");
  s=new Sim();s.temp=131;s.finish();check(s.enters==0,"Temperature");
  s=new Sim();s.sw=0xC8;s.finish();check(s.enters==0,"P/N");
  s=new Sim();s.sw=0x68;s.finish();check(s.enters==0,"Throttle");
  s=new Sim();s.sw=0xF8;s.finish();check(s.enters==0,"AC");
  s=new Sim();s.clutch=32;s.finish();check(s.enters==0,"Clutch");
  s=new Sim();s.stag="STAG no fresh sample";s.finish();check(s.enters==0,"No fuel confirmation");
  s=new Sim();s.badC3=true;s.finish();check(s.enters==1&&s.exits==1&&s.p.releaseVerified(),"Uncertain activation release");
  s=new Sim();s.untilActive();s.p.requestStop("stop");s.finish();check(s.exits==1&&s.p.releaseVerified(),"User cancellation");
  s=new Sim();s.untilActive();s.speed=2;s.finish();check(s.exits==1&&s.p.releaseVerified(),"Motion release");
  s=new Sim();s.untilActive();s.badF3=true;s.p.requestStop("stop");s.finish();check(s.exits==2&&s.p.releasePending()&&!s.p.releaseVerified(),"Unverified release");
  s=new Sim();s.untilActive();s.stuck=true;s.p.requestStop("stop");s.finish();check(s.exits==2&&s.p.releasePending(),"Stuck flag");
  s=new Sim();s.neverFixed=true;s.finish();check(s.exits==1&&s.p.releaseVerified()&&!s.p.failure().isEmpty(),"Unconfirmed mode");
  s=new Sim();s.untilActive();s.p.transportLost("disconnect");check(s.p.releasePending()&&s.p.summary().contains("НЕ ПОДТВЕРЖДЕНО"),"Connection lost");
  s=new Sim();s.p.requestStop("stop");s.finish();check(s.enters==0&&s.exits==0,"Cancelled before sending");
  System.out.println("IscActuatorPlanTest OK");
 }
}
