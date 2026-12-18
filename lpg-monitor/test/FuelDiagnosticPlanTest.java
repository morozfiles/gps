package ua.stag.lpgmonitor;
public final class FuelDiagnosticPlanTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  check(FuelDiagnosticPlan.decodeObd("015E","41 5E 00 16").equals("1.100 L/h"));
  check(FuelDiagnosticPlan.decodeObd("0110","4110012C").equals("3.000 g/s"));
  check(FuelDiagnosticPlan.decodeObd("015E","NO DATA").isEmpty());
  // Recorded replies from Space Star via Car Scanner.
  check(FuelDiagnosticPlan.parseA0("A004","486B00E01EB1")==30);
  check(FuelDiagnosticPlan.parseA0("A006","48 6B 00 E0 1D B0")==29);
  check(FuelDiagnosticPlan.parseA0("A02F","486B00E00093")==0);
  check(FuelDiagnosticPlan.parseA0("A029","486B00E0099C")==9);
  check(FuelDiagnosticPlan.parseA0("A029","A029\rE009\r>")==9);
  check(FuelDiagnosticPlan.parseA0("A004","486B00E01EB0")==-1);
  check(FuelDiagnosticPlan.parseA0("A004","A004\rNO DATA")==-1);
  check(FuelDiagnosticPlan.parseA0("A004","E01E00")==-1);
  check(FuelDiagnosticPlan.parseA0("A004","E01E\rE01F")==-1);
  for(int scenario=0;scenario<4;scenario++){
   boolean obd=scenario!=3,a0=scenario==0,rawInit=scenario==2;
   FuelDiagnosticPlan p=new FuelDiagnosticPlan();boolean raw=false,rate=false,ipw=false,a0Seen=false,resetAfterA0=false;int steps=0;
   while(p.command()!=null&&steps++<200){
    String c=p.command();raw|=c.equals("ATIIA01");rate|=c.equals("015E");ipw|=c.equals("29");a0Seen|=c.equals("A029");
    if(a0Seen&&c.equals("ATZ"))resetAfterA0=true;
    String reply=c.equals("0100")&&obd?"4100BE3EB810":
      a0&&c.equals("A004")?"486B00E01EB1":
      a0&&c.equals("A029")?"486B00E0099C":
      a0&&c.equals("A02A")?"E02C":
      c.equals("ATSI")?(rawInit?"BUS INIT: OK":"BUS INIT: ERROR"):
      c.equals("29")?"290A":"NO DATA";
    p.accept(c,reply,steps*500,"STAG test");
   }
   check(p.done());check(rate==obd);check(a0Seen==obd);check(raw==!a0);check(ipw==rawInit);
   if(a0){check(!resetAfterA0);check(p.report().contains("candidate_ipw_2byte_ms=2.348"));check(p.report().contains("MUT A0 valid replies=19"));}
   else check(p.report().contains("MUT A0 valid replies=0"));
  }
  System.out.println("PASS: OBD + Mitsubishi A0 on the existing session, real checksums, candidate IPW, raw fallback bounded");
 }
}
