package ua.stag.lpgmonitor;
public final class SpeedMuxTest {
 static void check(boolean v){if(!v)throw new AssertionError();}
 static SpeedMux.Sample s(int source,double v,long time){return new SpeedMux.Sample(source,"a",v,time);}
 public static void main(String[] args){
  SpeedMux.Sample g=s(SpeedMux.GPS,60,1000),n=s(SpeedMux.NAV,50,1000),o=s(SpeedMux.OBD,40,1000);
  check(SpeedMux.choose(1000,g,n,o,SpeedMux.ACTIVE)==n);
  check(SpeedMux.choose(1000,g,n,o,SpeedMux.INACTIVE)==g);
  check(SpeedMux.choose(1000,g,null,o,SpeedMux.ACTIVE)==g);
  check(SpeedMux.choose(1000,null,n,o,SpeedMux.ACTIVE)==n);
  check(SpeedMux.choose(5000,s(SpeedMux.GPS,60,5000),n,o,SpeedMux.ACTIVE).source==SpeedMux.GPS);
  check(!SpeedMux.mayOpenObd(1000,null,null,SpeedMux.ACTIVE));
  check(SpeedMux.choose(1000,s(SpeedMux.GPS,181,1000),n,o,SpeedMux.ACTIVE)==n);
  check(SpeedMux.choose(1000,null,null,o,SpeedMux.ACTIVE)==null);
  check(SpeedMux.choose(1000,null,null,o,SpeedMux.UNKNOWN)==null);
  check(SpeedMux.choose(1000,null,null,o,SpeedMux.INACTIVE)==o);
  check(!SpeedMux.mayOpenObd(1000,g,n,SpeedMux.INACTIVE));
  check(!SpeedMux.mayOpenObd(1000,null,null,SpeedMux.UNKNOWN));
  check(SpeedMux.mayOpenObd(1000,null,null,SpeedMux.INACTIVE));
  check(SpeedMux.choose(5000,g,n,o,SpeedMux.INACTIVE)==null);
  check(SpeedMux.speedOK(180)&&!SpeedMux.speedOK(180.01)&&SpeedMux.speedOK(0));
  SpeedMux t=new SpeedMux();t.accept(g,1000);t.accept(s(SpeedMux.GPS,60,2000),2000);
  check(Math.abs(t.distance-60.0/3.6)<1e-8);t.accept(s(SpeedMux.GPS,60,2000),2500);check(Math.abs(t.distance-60.0/3.6)<1e-8);
  t.accept(s(SpeedMux.NAV,50,3000),3000);check(t.gaps==1);
  t.accept(null,4000);t.accept(null,5000);check(t.gaps==2);
  t.accept(s(SpeedMux.OBD,40,6000),6000);check(Math.abs(t.distance-60.0/3.6)<1e-8);
  check(Double.isNaN(FuelModel.instantPer100(1.3,0))&&Double.isNaN(FuelModel.instantPer100(1.3,181)));
  // Zero-speed GPS is valid and prevents an independent connection.
  SpeedMux.FallbackGate gate=new SpeedMux.FallbackGate();
  for(long now=1000;now<=21000;now+=1000)
   check(!gate.observe(now,s(SpeedMux.GPS,0,now),null,SpeedMux.INACTIVE));
  // Repeated gaps shorter than five seconds must not cause reconnect loops.
  for(long now=22000;now<=52000;now+=1000){
   SpeedMux.Sample sporadic=(now%6000==4000)?s(SpeedMux.GPS,0,now):null;
   check(!gate.observe(now,sporadic,null,SpeedMux.INACTIVE));
  }
  gate.resetLoss();
  check(!gate.observe(60000,null,null,SpeedMux.INACTIVE));
  check(!gate.observe(64999,null,null,SpeedMux.INACTIVE));
  check(gate.observe(65000,null,null,SpeedMux.INACTIVE));
  check(gate.canAttempt(65000));gate.attempted(65000);
  check(!gate.observe(66000,s(SpeedMux.GPS,0,66000),null,SpeedMux.INACTIVE));
  check(!gate.observe(67000,null,null,SpeedMux.INACTIVE));
  check(gate.observe(72000,null,null,SpeedMux.INACTIVE));
  check(!gate.canAttempt(76999)&&gate.canAttempt(77000));
  check(!gate.observe(78000,null,s(SpeedMux.NAV,0,78000),SpeedMux.ACTIVE));
  check(!gate.observe(99000,null,null,SpeedMux.ACTIVE));
  check(!gate.observe(100000,null,null,SpeedMux.UNKNOWN));
  check(!gate.observe(101000,null,null,SpeedMux.INACTIVE));
  // Gate does not extend a stale GPS measurement's validity.
  check(SpeedMux.choose(5000,s(SpeedMux.GPS,0,1000),null,null,SpeedMux.INACTIVE)==null);
  System.out.println("PASS: navigator launch priority, GPS fallback, guarded OBD, stale/180 limit, source switches and no duplicate distance");
 }
}
