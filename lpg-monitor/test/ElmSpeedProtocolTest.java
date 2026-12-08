package ua.stag.lpgmonitor;
public final class ElmSpeedProtocolTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void setup(ElmSpeedProtocol p){for(String cmd:ElmSpeedProtocol.SETUP){check(cmd.equals(p.command()));p.accept(cmd,"OK");}}
 public static void main(String[] args){
  ElmSpeedProtocol p=new ElmSpeedProtocol("");setup(p);
  check(p.command().equals("ATSP3"));p.accept("ATSP3","OK");
  check(p.command().equals("010D"));check(p.accept("010D","41 0D 28\r")==40);
  check(p.working.equals("3"));check(p.accept("010D","410D00")==0);
  for(int n=0;n<3;n++)p.accept("010D","NO DATA");check(p.command().equals("ATSP4"));
  p.accept("ATSP4","?");check(p.command().equals("ATSP5"));p.accept("ATSP5","OK");
  check(p.accept("010D","010D\rSEARCHING...\r41 0D 36")==54);
  check(p.working.equals("5"));check(Double.isNaN(ElmSpeedProtocol.parseObd("010D\rNO DATA")));
  check(Double.isNaN(ElmSpeedProtocol.parseObd("41 0D FF")));
  ElmSpeedProtocol q=new ElmSpeedProtocol("5");setup(q);check(q.command().equals("ATSP5"));
  ElmSpeedProtocol m=new ElmSpeedProtocol("MUT");setup(m);for(String cmd:ElmSpeedProtocol.MUT){check(cmd.equals(m.command()));m.accept(cmd,"OK");}
  check(m.accept("2F","2F 15")==42);check(Double.isNaN(ElmSpeedProtocol.parseMut("2F")));
  SpeedMux d=new SpeedMux();d.accept(new SpeedMux.Sample(SpeedMux.OBD,"x",36,1000),1000);d.accept(new SpeedMux.Sample(SpeedMux.OBD,"x",36,2000),2000);check(Math.abs(d.distance-10)<0.0001);
  System.out.println("PASS: ELM K-Line protocol fallback, OBD/MUT speed, saved protocol, distance");
 }
}
