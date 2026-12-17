package ua.stag.lpgmonitor;
public final class FuelDiagnosticPlanTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  check(FuelDiagnosticPlan.decodeObd("015E","41 5E 00 16").equals("1.100 L/h"));
  check(FuelDiagnosticPlan.decodeObd("0110","4110012C").equals("3.000 g/s"));
  check(FuelDiagnosticPlan.decodeObd("015E","NO DATA").isEmpty());
  for(boolean obd:new boolean[]{true,false}){
   FuelDiagnosticPlan p=new FuelDiagnosticPlan();boolean mut=false,rate=false,ipw=false;int steps=0;
   while(p.command()!=null&&steps++<200){
    String c=p.command();mut|=c.equals("ATIIA01");rate|=c.equals("015E");ipw|=c.equals("29");
    String reply=c.equals("0100")&&obd?"4100FFFFFFFF":c.equals("29")?"290A":"NO DATA";
    p.accept(c,reply,steps,"STAG test");
   }
   check(p.done()&&mut&&ipw);check(rate==obd);
   check(p.report().contains("290A"));
  }
  System.out.println("PASS: fuel diagnostic reads both protocols, fallback, raw responses and standard fuel-rate decode");
 }
}
