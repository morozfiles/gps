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
  testSearch(FuelDiagnosticPlan.ENGINE_OFF);
  testSearch(FuelDiagnosticPlan.PETROL_IDLE);
  testSearch(FuelDiagnosticPlan.PETROL_LOAD);
  testSearchStops();
  testShortlistAndRetry();
  testMcd();
  testFactoryPulse();
  System.out.println("PASS: OBD + Mitsubishi A0, checksum, bounded raw fallback, factory search table/guards");
 }
 static void testMcd(){
  {
   FuelDiagnosticPlan p=new FuelDiagnosticPlan(FuelDiagnosticPlan.MCD_LIVE);
   check(p.mcd()&&p.live()&&!p.guided());
   check(FuelDiagnosticPlan.mcdRate(0)==0&&Double.isNaN(FuelDiagnosticPlan.mcdRate(65535)));
   check(FuelDiagnosticPlan.rateText(115).equals("0.78"));
   p.beginCapture();
   String row="01 40 37 1A 00 6B C1 C4 00 8C 00 00 00 00 0E <DATA ERROR\r";
   StringBuilder b=new StringBuilder(row);
   p.sample(b,500,"STAG age=50ms БЕНЗИН • 810 об/мин");
   check(p.prompt(501).contains("Бензин ≈ 0.73")&&p.prompt(501).contains("100 °C"));
   check(p.remaining(500,0)==120000&&p.remaining(120500,0)==0);
   check(p.prompt(2100).contains("Нет свежего кадра"));
   b.append(row);p.sample(b,2300,"STAG age=60ms ГАЗ • 810 об/мин");
   check(p.prompt(2301).contains("Газ • бенз. экв.")&&p.report().contains("rpm_est=812.50"));
   b.append("01 40 C8 00 00 00 A7 C4 00 8B 00 00 00 00 FF\r");
   p.sample(b,2800,"STAG no fresh sample");
   check(p.prompt(2801).contains("Экв. ЭБУ ≈ 0.00"));
  }
  {
   String row="01 40 37 1A 00 6B C1 C4 00 8C 00 00 00 00 0E <DATA ERROR";
   check(FuelDiagnosticPlan.mcdQuantity(row)==107);
   check(FuelDiagnosticPlan.mcdQuantity(row.replace("0E","0F"))==-1);
   check(FuelDiagnosticPlan.mcdQuantity(row.replace("0E ",""))==-1);
   check(FuelDiagnosticPlan.mcdQuantity(row+" 00")==-1);
   FuelDiagnosticPlan p=new FuelDiagnosticPlan(FuelDiagnosticPlan.MCD_RUN);
   p.beginCapture();
   StringBuilder b=new StringBuilder(row.substring(0,49));
   p.sample(b,100,"STAG no fresh sample");
   b.append(row.substring(49)).append("\r");
   p.sample(b,200,"STAG age=123ms");
   check(p.remaining(200,0)==120000&&p.report().contains("q=107")&&p.summary().contains("STAG: 1"));

  }
  {
   FuelDiagnosticPlan p=new FuelDiagnosticPlan(FuelDiagnosticPlan.MCD_RUN);
   check(p.mcd()&&p.guided()&&"ATZ".equals(p.command()));
   p.beginCapture();
   StringBuilder b=new StringBuilder("01 40 38 19 00 7C");
   p.sample(b,100,"partial");check(p.remaining(100,0)==19900);
   b.append(" C1 C4 00 83 00 00 00 00 16\r\n");
   p.sample(b,200,"paired");check(p.remaining(200,0)==120000);
   check(p.step(20199)==0&&p.step(20200)==1&&p.step(120200)==5);
   check(p.remaining(120200,0)==0);
   b.append(b.toString());p.sample(b,6200,"steady");p.sample(b,6300,"duplicate");
   check(p.report().contains("q=124")&&p.report().contains("124.00 • n=1")&&!p.report().contains("duplicate"));
  }
  String frame="01 00 00 00 01 17 00 00 00 00 00 00 00 00 19";
  check(FuelDiagnosticPlan.mcdQuantity(frame)==279);
  check(FuelDiagnosticPlan.mcdQuantity(frame.replace("19","18"))==-1);
  check(FuelDiagnosticPlan.mcdQuantity("01 00")==-1);
  for(int scenario=0;scenario<8;scenario++){
   FuelDiagnosticPlan p=new FuelDiagnosticPlan(FuelDiagnosticPlan.MCD);int steps=0,monitored=0,baud=0,dumps=0;boolean fallback=false;
   while(p.command()!=null&&steps++<50){
    String c=p.command();check(c.startsWith("AT"));if(c.equals("ATMA"))monitored++;
    if(c.equals("ATIB15"))baud++;if(c.equals("ATBD"))dumps++;
    if(c.equals("ATSP4"))fallback=true;
    boolean valid=scenario==0||scenario==5||(scenario==6&&fallback);
    String raw=c.equals("ATMA")?(valid?frame+"\r"+frame:scenario==3?frame+"\nMONITOR_STOP_TIMEOUT":"NO DATA"):"OK";
    if(scenario==1&&c.equals("ATIIA10")||scenario==7&&c.equals("ATIB15"))raw="?";
    if(scenario==4||scenario==5)if(c.equals("ATSI"))raw="BUS INIT: ...ERROR";
    p.accept(c,raw,steps*1000,"STAG test");
   }
   check(p.done()&&steps<50);
   check(fallback==(scenario==2||scenario==4||scenario==6));
   check(baud==(fallback?2:1));
   check(monitored==(fallback?2:scenario==1||scenario==7?0:1));
   check(dumps>=monitored);
   check(p.failure().isEmpty()==(scenario==0||scenario==5||scenario==6));
   if(scenario==4||scenario==5)check(p.report().contains("MCD_INIT_UNCONFIRMED"));
   if(scenario==0||scenario==5||scenario==6)check(p.report().contains("MCD valid frames=2"));
   if(scenario==3)check(p.report().contains("MCD valid frames=1"));
  }
 }
 static void testFactoryPulse(){
  check(FuelDiagnosticPlan.voltageCorrectionUs(18)==272);
  check(FuelDiagnosticPlan.voltageCorrectionUs(24)==360);
  check(FuelDiagnosticPlan.effectivePulseUs(2364,18)[0]==2092);
  check(FuelDiagnosticPlan.effectivePulseUs(2208,17)[0]==1948);
  check(FuelDiagnosticPlan.effectivePulseUs(3208,24)[0]==2848);
  check(FuelDiagnosticPlan.effectivePulseUs(1280,18)==null);
  check(FuelDiagnosticPlan.effectivePulseUs(2365,18)==null);
  for(int scenario=0;scenario<=1;scenario++){
   FuelDiagnosticPlan p=new FuelDiagnosticPlan(FuelDiagnosticPlan.FACTORY_PULSE);
   int steps=0;
   while(p.command()!=null&&steps++<260){
    String cmd=p.command();
    boolean sample=p.stage().contains("pass=");
    String raw=searchReply(cmd,true,false);
    if(sample){
     if(cmd.equals("010C"))raw="486B00410C0BB8C3";
     else if(cmd.equals("A02F"))raw="486B00E00093";
     else if(cmd.equals("A029"))raw="486B00E0099C";
     else if(cmd.equals("A02A"))raw="486B00E03CCF";
     else if(cmd.equals("A079"))raw=scenario==0?"486B00E012A5":"NO DATA";
     else throw new AssertionError("unexpected probe "+cmd);
    }
    p.accept(cmd,raw,steps*500L,"STAG test");
   }
   check(p.done()&&steps<260);
   check(p.failure().isEmpty()==(scenario==0));
   check(p.summary().contains(scenario==0?"30/30":"0/30"));
   if(scenario==0)check(p.report().contains("candidate_effective_us=2092..2092"));
  }
 }
 static String searchReply(String cmd,boolean running,boolean moving){
  if(cmd.equals("0100"))return "4100BE3EB810";
  if(cmd.equals("010C"))return running?"410C0BC0":"410C0000";
  if(cmd.startsWith("AT"))return "OK";
  if(cmd.equals("A021"))return running?"E018":"E000";
  if(cmd.equals("A02F"))return moving?"E002":"E000";
  if(cmd.equals("A029"))return running?"E009":"E000";
  if(cmd.equals("A02A"))return running?"E064":"E000";
  if(cmd.equals("A004"))return "486B00E01DB0";
  int id=Integer.parseInt(cmd.substring(2),16);
  return id%3==0?"E007":"NO DATA";
 }
 static void testSearch(String mode){
  FuelDiagnosticPlan p=new FuelDiagnosticPlan(mode);
  int[][] seen=new int[2][192];int steps=0;
  while(p.command()!=null&&steps++<600){
   String c=p.command(),stage=p.stage();
   if(c.startsWith("A0")){
    int id=Integer.parseInt(c.substring(2),16);
    check(id>=1&&id<=0xBF);
    if(stage.contains("pass=1/2"))seen[0][id]++;
    if(stage.contains("pass=2/2"))seen[1][id]++;
   }else check(c.startsWith("AT")||c.equals("0100")||c.equals("010C"));
   p.accept(c,searchReply(c,!mode.equals(FuelDiagnosticPlan.ENGINE_OFF),false),steps*500,"STAG sample");
  }
  check(p.done()&&p.failure().isEmpty()&&steps<600);
  for(int pass=0;pass<2;pass++)for(int id=1;id<=0xBF;id++)check(seen[pass][id]>0);
  check(p.report().contains("SEARCH mode="+mode+"; pass=2; attempts=438;"));
  check(p.report().contains("complete=true"));
  check(p.report().contains("NO DATA"));
 }
 static void testShortlistAndRetry(){
  FuelDiagnosticPlan p=new FuelDiagnosticPlan(FuelDiagnosticPlan.PETROL_CANDIDATES);
  int steps=0;boolean retried=false;int[] phase=new int[6];int delays=0;
  while(p.command()!=null&&steps++<300){
   String cmd=p.command(),stage=p.stage();
   String reply=searchReply(cmd,true,false);
   if(stage.contains("attempt=1/3")&&(cmd.equals("0100")||cmd.equals("010C")))reply="BUS INIT: ...ERROR";
   for(int i=0;i<6;i++)if(stage.contains("pass="+(i+1)+"/6"))phase[i]++;
   p.accept(cmd,reply,steps*500,"STAG sample");
   if(p.nextDelayMillis()==4500)retried=true;
   if(p.nextDelayMillis()==6500)delays++;
  }
  check(p.done()&&p.failure().isEmpty()&&retried&&delays==2);
  for(int n:phase)check(n==36);
  check(p.report().contains("HANDSHAKE_RETRY"));
  check(p.report().contains("pass=6; attempts=216;"));
 }
 static void testSearchStops(){
  for(int scenario=0;scenario<4;scenario++){
   FuelDiagnosticPlan p=new FuelDiagnosticPlan(FuelDiagnosticPlan.ENGINE_OFF);int steps=0;
   while(p.command()!=null&&steps++<600){
    String c=p.command();
    String reply=searchReply(c,scenario==0,scenario==1);
    if(scenario==2&&c.equals("A021"))reply="NO DATA";
    if(scenario==3&&c.equals("0100"))reply="NO DATA";
    if(scenario==3&&c.equals("010C"))reply="NO DATA";
    p.accept(c,reply,steps*500,"STAG sample");
   }
   check(p.done()&&!p.failure().isEmpty()&&steps<60);
   check(p.report().contains("complete=false"));
  }
 }
}
