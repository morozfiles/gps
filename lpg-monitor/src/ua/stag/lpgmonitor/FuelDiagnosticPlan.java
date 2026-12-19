package ua.stag.lpgmonitor;
import java.util.*;
import java.util.regex.*;

/** Fuel diagnostics. Extended search uses only A0 table reads in the established ISO 9141-2 session. */
final class FuelDiagnosticPlan {
 static final String[] OBD={"0100","0120","0140","0160","0103","0104","0105","0106","0107","010A","010B","010C","010D","010F","0110","0111","0114","0115","0122","0123","0133","0142","0144","0151","0152","0159","015E"};
 static final String[] MUT={"21","29","2A","1A","2C","38","11","12","13","14","15","16","17","0C","0D","0E","0F","2F","3C"};
 // Mitsubishi enhanced mode A0 over an already-open ISO 9141-2 session.
 // Short diagnostic probes known IDs; extended search separately uses A0 table reads. A0 returns E0 + one data byte.
 static final String[] A0={"04","06","21","29","2A","14","17","1A","2C","31","3A","07","0C","0D","0E","0F","2F","3C","38"};
 private final String[] protocols={"3","4","5","0"};
 private final ArrayDeque<String> queue=new ArrayDeque<>();
 private final StringBuilder report=new StringBuilder("FUEL DIAGNOSTIC OBD-II + MUT-II\nMUT meanings/scales are ECU-dependent; raw replies retained.\n");
 private int index;private boolean mut,a0,a0Repeated,done,obdFound;private int obdResponses,mutResponses,a0Responses;private int prevIpwHigh=-1;private long prevIpwAt;
 private String stage="OBD-II ISO/KWP";
 static final String ENGINE_OFF="ENGINE_OFF", PETROL_IDLE="PETROL_IDLE", PETROL_LOAD="PETROL_LOAD", PETROL_CANDIDATES="PETROL_CANDIDATES", FACTORY_PULSE="FACTORY_PULSE", MCD="MCD";
 private static final String[] CANDIDATES={"21","29","2A","2F","04","1A","20","3C","5A","5B","5C","5D","5E","5F","79","7A","7B","7C","7D","7E","7F","9A","9B","A1","A2","A3","A7","A8","A9","AA","AC","B9"};
 private final String searchMode;
 private final IscDiagnosticPlan isc;
 private final IscActuatorPlan actuator;
 private int searchPass,searchTotal,searchDone,searchHandshakeReplies,searchReadReplies,searchReadAttempts;
 private boolean searchRpmConfirmed;
 private int handshakeAttempt=1;private long delayMillis=150;
 private String failure="";
 FuelDiagnosticPlan(){this(null);}
 FuelDiagnosticPlan(String mode){
  searchMode=mode;
  isc=IscDiagnosticPlan.supports(mode)?new IscDiagnosticPlan(mode):null;
  actuator=IscActuatorPlan.MODE.equals(mode)?new IscActuatorPlan():null;
  if(isc!=null||actuator!=null)return;
  if(mode==null){setupObd();return;}
  if(mcd()){
   report.append("MCD mode="+mode+"; RX timestamps in ms; STAG latest at reception; phase labels are prompts only.\n");
   if(guided())for(int i=0;i<STEPS.length;i++)report.append("STEP "+(i+1)+" "+STEPS[i]+"\n");
   report.append("MCD broadcast experiment: ROM 88460011; slow init 0x10; suspected 15625 baud (BRR 0x1F vs ISO 9141 0x2F). ISO 9141-2 then KWP slow init if no confirmed frames. Wait for data up to 20 s, ATBD/ATKW retained (not proof of wire data). No ECU write, no actuator test. Estimate only: Q x 234 us per 0.5 s, MD319791 230 cc/min at 300 kPa adjusted to 333.5 kPa. Gas mode = petrol equivalent only. ROM 88460009 scale unverified.\n");
   setupMcd(3);return;
  }
  if(!ENGINE_OFF.equals(mode)&&!PETROL_IDLE.equals(mode)&&!PETROL_LOAD.equals(mode)&&!PETROL_CANDIDATES.equals(mode)&&!FACTORY_PULSE.equals(mode))throw new IllegalArgumentException("search mode");
  report.append("FACTORY FUEL SEARCH: ").append(mode).append("\nOnly ISO9141-2 mode A0 table reads 01..BF; no raw MUT commands, actuator tests, writes or DTC clear.\nTimed passes; periodic reference RPM, injection pulse and vehicle speed. Unknown byte meanings are not asserted.\n");
  if(PETROL_CANDIDATES.equals(mode))report.append("SHORTLIST: six cycles, 2 baseline / 2 load / 2 return; raw candidates only.\n");
  if(factoryPulse())report.append("ROM 88460011 hypothesis: A029/2A = corrected electrical pulse (us); A079 = low byte of voltage compensation. Invert ROM correction table; no MCD quantity units verified, no changes to live consumption.\n");
  setupSearchHandshake();
 }
  static final String MCD_RUN="MCD_RUN";
 private static final String[] STEPS={"Бензин • холостой ход, обогрев выключен","Бензин • включи обогрев заднего стекла, холостой ход","Выключи обогрев • плавно подними до 1500 об/мин","Бензин • плавно подними до 2000 об/мин","Отпусти педаль • вернись на холостой ход","На холостом ходу переключись на газ, если доступен"};
 private long firstFrame=-1;
 private int cursor,paired,freshStag;
 private boolean currentStag;
 private final long[] sums=new long[STEPS.length];
 private final int[] counts=new int[STEPS.length];
 static final String MCD_LIVE="MCD_LIVE";
 boolean live(){return MCD_LIVE.equals(searchMode);}
 // ROM 88460011: Q = min(65535, round(2 * snapshot / 117)).
 // The working assumption is 4 us per effective pulse tick and a 500 ms window.
 // Reference profile only. Never apply the STAG pulse/dead-time corrections here.
 static double mcdRate(double q){return mcdReference(q)*PetrolModel.PROFILE_FACTOR;}
 static double mcdReference(double q){
  if(!(q>=0&&q<65535))return Double.NaN;
  return q*234e-6/0.5*PetrolModel.FLOW_CC_MIN*0.06;
 }
 static String rateText(double q){double v=mcdRate(q);return Double.isFinite(v)?String.format(Locale.ROOT,"%.2f",v):"—";}
 private String panel="";
 private long latest=-1;
 private int prevStep=-1,winCount,winIndex;
 private final int[] window=new int[4];
 private String lastMode="";
 private final int[] validRates=new int[STEPS.length];
 private final long[] rateSums=new long[STEPS.length];
 private int gaps;
 private void decodeMcd(String line,int q,String stag,long now,int i,boolean stable){
  String h=line.split("<",2)[0].replaceAll("\\s+","");
  int[] d=new int[15];for(int j=0;j<15;j++)d[j]=Integer.parseInt(h.substring(2*j,2*j+2),16);
  String mode=currentStag&&stag.contains(" БЕНЗИН ")?"Бензин":currentStag&&stag.contains(" ГАЗ •")?"Газ":"Топливо неизвестно";
  boolean gap=latest>=0&&now-latest>1500;
  if(gap)gaps++;
  if(gap||prevStep!=i||!mode.equals(lastMode)||q==0||q==65535){winCount=winIndex=0;}
  latest=now;prevStep=i;lastMode=mode;
  if(q!=65535){
   window[winIndex]=q;winIndex=(winIndex+1)%4;winCount=Math.min(4,winCount+1);
   if(stable){validRates[i]++;rateSums[i]+=q;}
  }
  double sum=0;for(int j=0;j<winCount;j++)sum+=window[j];
  double rpm=d[3]*31.25,volts=d[6]*0.07333;
  int temp=d[9]-40;
  String approx=rateText(winCount==0?Double.NaN:sum/winCount);
  String label=mode.equals("Бензин")?"Бензин ≈ ":mode.equals("Газ")?"Газ • бенз. экв. ≈ ":"Экв. ЭБУ ≈ ";
  panel=label+approx+" л/ч   •   Q "+q+"\n"+Math.round(rpm)+" об/мин   •   "+temp+" °C   •   "+String.format(Locale.ROOT,"%.1f В",volts)
   +"\n"+(currentStag?"STAG • "+mode:"STAG • нет свежих данных")+"   •   кадров "+paired;
  report.append(String.format(Locale.ROOT,"MCD_DECODE ms=%d step=%d fuel=%s Q=%d sum_ms_est=%.3f petrol_equiv_lph_est=%.5f rpm_est=%.2f coolant_C_est=%d volts_est=%.2f flags=%02X load_raw=%d mut15_raw=%d speed_sum=%d stable=%b gap=%b\n",
   now,i+1,mode,q,q==65535?Double.NaN:q*0.234,mcdRate(q),rpm,temp,volts,d[1],d[2],d[7],d[8],stable,gap));
 }
 boolean guided(){return MCD_RUN.equals(searchMode);}
 boolean mcd(){return MCD.equals(searchMode)||guided()||live();}
 void beginCapture(){cursor=0;firstFrame=-1;}
 int step(long now){return guided()?(int)Math.min(STEPS.length-1,Math.max(0,now-firstFrame)/20000):0;}
 long remaining(long now,long sent){
  if(live()&&firstFrame>=0)return 120000-(now-firstFrame);
  if(!guided()||firstFrame<0)return 20000-(now-sent);
  return STEPS.length*20000L-(now-firstFrame);
 }
 String prompt(long now){
  if(firstFrame<0)return "Ожидание первого кадра MCD";
  String shown=now-latest>1500?"Нет свежего кадра MCD":panel;
  if(live())return "MCD • осталось "+Math.max(0,(120999-now+firstFrame)/1000)+" с\n"+shown;
  if(!guided())return "Зажигание без запуска\n"+shown;
  int i=step(now);long left=(i+1)*20000L-(now-firstFrame);
  if(left<=0)return "Завершение • холостой ход";
  return "Этап "+(i+1)+" из "+STEPS.length+" • ещё "+((left+999)/1000)+" с\n"+STEPS[i]+"\n"+shown;
 }
 // ELM lines may span multiple BLE notifications. Timestamp the terminating delimiter.
 void sample(StringBuilder data,long now,String stag){
  for(int k=cursor;k<data.length();k++){
   char c=data.charAt(k);if(c!='\r'&&c!='\n'&&c!='>')continue;
   String line=data.substring(cursor,k).trim();cursor=k+1;
   int q=mcdQuantity(line);if(q<0)continue;
   if(firstFrame<0)firstFrame=now;
   int i=step(now);paired++;
   currentStag=stag.startsWith("STAG age=");
   if(currentStag)freshStag++;
   long dt=now-firstFrame;
   report.append("MCD_RX ms=").append(now).append(" dt=").append(dt).append(" step=").append(i+1)
    .append(" q=").append(q).append(" raw=").append(line).append(" | ").append(stag).append('\n');
   boolean stable=!guided()||dt>=i*20000L+5000&&dt<(i+1)*20000L;
   decodeMcd(line,q,stag,now,i,stable);
   if(stable){counts[i]++;sums[i]+=q;}
  }
 }
 String mcdSummary(){
  StringBuilder b=new StringBuilder("Кадров MCD: ").append(mcdFrames).append(" • со свежими данными STAG: ").append(freshStag);
  if(guided()&&paired>0&&freshStag==0)b.append("\nНет данных STAG для сравнения");
  b.append("\nСреднее Q и бензиновый эквивалент ЭБУ");
  for(int i=0;i<(guided()?STEPS.length:1);i++)b.append("\n").append(i+1).append(". ").append(counts[i]==0?"—":String.format(Locale.ROOT,"%.2f",sums[i]/(double)counts[i])).append(" • n=").append(counts[i]).append(" • ≈ ").append(validRates[i]==0?"—":rateText(rateSums[i]/(double)validRates[i])).append(" л/ч");
  b.append("\nПауз >1,5 с: ").append(gaps).append(". В поездку не записано.");
  return b.toString();
 }
 static int mcdQuantity(String line){
  // KWP monitoring can append an ELM status to a complete MCD frame.
  // Preserve the raw capture and still require exact size, prefix and checksum.
  String payload=line.trim().toUpperCase(Locale.ROOT);
  if(payload.endsWith("<DATA ERROR"))payload=payload.substring(0,payload.length()-"<DATA ERROR".length());
  String hex=payload.replaceAll("\\s+","");
  if(!hex.matches("01[0-9A-F]{28}"))return -1;
  int sum=0;for(int i=0;i<28;i+=2)sum+=Integer.parseInt(hex.substring(i,i+2),16);
  if((sum&255)!=Integer.parseInt(hex.substring(28,30),16))return -1;
  return Integer.parseInt(hex.substring(8,12),16);
 }
 private int mcdFrames,mcdProtocol;private boolean mcdInitFailed;
 private void setupMcd(int protocol){
  mcdProtocol=protocol;mcdInitFailed=false;failure="";queue.clear();
  Collections.addAll(queue,"ATZ","ATE0","ATL0","ATS1","ATH1","ATSP"+protocol,"ATAL","ATKW0","ATIB15","ATIIA10","ATSI","ATBD","ATKW","ATMA","ATBD","ATPC","ATZ");
  stage="MCD: 15625 бод / "+(protocol==3?"ISO 9141-2":"KWP 5-baud")+" / адрес 0x10";
  report.append("MCD_ATTEMPT protocol=").append(protocol).append(" baud=15625\n");
 }
 private void acceptMcd(String cmd,String raw,long elapsed,String stag){
  report.append(elapsed).append(" MCD SP").append(mcdProtocol).append(" ").append(cmd).append(" =>\n").append(raw).append("\n| ").append(stag).append('\n');
  if("ATMA".equals(cmd)){
   for(String line:raw.split("[\\r\\n]+")){
    int q=mcdQuantity(line);
    if(q>=0){mcdFrames++;report.append("MCD_FRAME candidate_fuel_count=").append(q).append(" raw=").append(line).append('\n');}
   }
   if(raw.contains("MONITOR_STOP_TIMEOUT")||raw.contains("MONITOR_INTERRUPTED")){
    stopSearch("Мониторинг прерван; сырые данные сохранены");return;
   }
   if(mcdFrames==0)failure=(mcdInitFailed?"Инициализация MCD не подтверждена; ":"")+"Нет подтверждённых 15-байтовых кадров MCD; журнал сохранён";
   stage="MCD: завершение";return;
  }
  String upper=raw.toUpperCase(Locale.ROOT);
  if("TIMEOUT".equals(raw)){stopSearch("Нет приглашения ELM");return;}
  // Wait for the previous ISO session to expire before trying address 10.
  if("ATIIA10".equals(cmd)&&upper.contains("OK"))delayMillis=10000;
  // Some ELM implementations reject the nonstandard handshake even when the
  // ECU sent keys. Attempt passive capture anyway, not another ECU request.
  if("ATSI".equals(cmd)&&(!upper.contains("OK")||upper.contains("ERROR"))){
   mcdInitFailed=true;report.append("MCD_INIT_UNCONFIRMED; continuing informational query and passive monitoring\n");
   stage="MCD: SP"+mcdProtocol+" инициализация не подтверждена, пассивный приём";return;
  }
  // ATKW and ATBD are informational queries only; clones may not support them.
  // A buffer dump can be stale or truncated and is not a confirmed MCD frame.
  if(!cmd.equals("ATZ")&&!cmd.equals("ATKW")&&!cmd.equals("ATBD")&&!cmd.equals("ATPC")&&(!upper.contains("OK")||upper.contains("ERROR"))){
   stopSearch("Команда "+cmd+" не подтверждена; журнал сохранён");return;
  }
  if("ATSI".equals(cmd))stage="MCD: 15625 бод / SP"+mcdProtocol+" / ожидание данных";
  if(queue.isEmpty()){
   if(mcdFrames==0&&mcdProtocol==3){
    report.append("MCD_FALLBACK: no validated frames in ISO 9141-2; try KWP slow init\n");
    setupMcd(4);
   }else done=true;
  }
 }
 private void setupSearchHandshake(){
  queue.clear();searchHandshakeReplies=0;searchRpmConfirmed=false;obdFound=false;prevIpwHigh=-1;
  Collections.addAll(queue,ElmSpeedProtocol.SETUP);
  Collections.addAll(queue,"ATSP3","0100","010C","ATH1","ATAL","A004","A021","A029");
  stage="MUT SEARCH handshake "+searchMode+" attempt="+handshakeAttempt+"/3";
 }
 private void retrySearchHandshake(String reason){
  if(handshakeAttempt>=3){stopSearch(reason+" (3 попытки)");return;}
  report.append("HANDSHAKE_RETRY ").append(reason).append('\n');
  handshakeAttempt++;delayMillis=4500;setupSearchHandshake();
 }
 long nextDelayMillis(){return actuator!=null?actuator.delay():isc!=null?isc.delay():delayMillis;}
 private boolean factoryPulse(){return FACTORY_PULSE.equals(searchMode);}
 private boolean shortlist(){return PETROL_CANDIDATES.equals(searchMode)||factoryPulse();}
 private int maxPasses(){return shortlist()?6:2;}
 private String phase(){return searchPass<=2?"BASELINE":searchPass<=4?"LOAD":"RETURN";}
 private String action(){return searchPass<=2?"ХХ: нагрузка выключена":searchPass<=4?"ВКЛЮЧИ кондиционер / обогрев":"ВЫКЛЮЧИ дополнительную нагрузку";}
 String failure(){return actuator!=null?actuator.failure():isc!=null?isc.failure():failure;}
 boolean isc(){return isc!=null||actuator!=null;}
 boolean actuator(){return actuator!=null;}
 boolean releasePending(){return actuator!=null&&actuator.possiblyActive();}
 boolean releaseVerified(){return actuator!=null&&actuator.released();}
 void requestStop(String reason){if(actuator!=null)actuator.requestStop(reason);}
 void iscManual(int flags){if(actuator!=null)actuator.manual(flags);}
 void iscEnter(){if(actuator!=null)actuator.requestEnter();}
 void iscRelease(){if(actuator!=null)actuator.requestRelease();}
 void iscLearn(){if(actuator!=null)actuator.requestLearn();}
 boolean iscPrepareEnter(long now,String stag){return actuator!=null&&actuator.prepareEnter(now,stag);}
 IscActuatorPlan.Snapshot iscSnapshot(long now){return actuator==null?null:actuator.snapshot(now);}
 void beforeSend(String cmd,long now){if(actuator!=null)actuator.beforeSend(cmd,now);}
 void transportLost(String reason){if(actuator!=null)actuator.transportLost(reason);}
 String summary(){if(mcd())return mcdSummary();return actuator!=null?actuator.summary():isc!=null?isc.summary():factoryPulse()?"Согласованных MUT замеров: "+pulseValid+"/"+pulseTotal+". Расход не изменён.":"";}
 private void stopSearch(String reason){failure=reason;queue.clear();done=true;}
 private void startSearchPass(){
  searchPass++;searchDone=0;queue.clear();
  // A0 is a table-read service on the verified ISO session. Never issue bare IDs,
  // or IDs >= C0 (actuation/special routines in native MUT implementations).
  if(factoryPulse()){
   pulseIndex=0;
   for(int i=0;i<5;i++)Collections.addAll(queue,PULSE_SEQUENCE);
   if(searchPass==3||searchPass==5)delayMillis=8500;
  }else if(shortlist()){
   for(String id:CANDIDATES)queue.add("A0"+id);
   Collections.addAll(queue,"A021","A029","A02A","A02F");
   if(searchPass==3||searchPass==5)delayMillis=6500;
  }else for(int id=1;id<=0xBF;id++){
   if((id-1)%32==0)Collections.addAll(queue,"A021","A029","A02A","A02F");
   queue.add(String.format(Locale.ROOT,"A0%02X",id));
  }
  if(!shortlist())Collections.addAll(queue,"A021","A029","A02A","A02F");
  searchTotal=queue.size();stage="MUT SEARCH "+searchMode+" pass="+searchPass+"/"+maxPasses()+(shortlist()?" phase="+phase():"");
 }
 private void acceptSearch(String cmd,String raw,long elapsed,String stag){
  String decoded="";int value=-1;
  if(cmd.startsWith("A0")){
   value=parseA0(cmd,raw);
   if(searchPass>0){searchReadAttempts++;searchDone++;}
   if(value>=0){
    a0Responses++;mutResponses++;decoded="raw_byte="+value;
    if(searchPass==0)searchHandshakeReplies++;else searchReadReplies++;
    if(cmd.equals("A021")){
     searchRpmConfirmed=true;decoded+=" reference_rpm="+fmt(value*31.25);
    }
    if(cmd.equals("A029")){prevIpwHigh=value;prevIpwAt=elapsed;decoded+=" candidate_ipw_ms="+fmt(value*.256);}
    if(cmd.equals("A02A")&&prevIpwHigh>=0&&elapsed-prevIpwAt>=0&&elapsed-prevIpwAt<=4000)
     decoded+=" candidate_ipw_2byte_ms="+fmt((256*prevIpwHigh+value)/1000.0);
    if(cmd.equals("A02F"))decoded+=" reference_speed_kmh="+(value*2);
   }else if(cmd.equals("A029"))prevIpwHigh=-1;
  }else{
   decoded=decodeObd(cmd,raw);
   if(!decoded.isEmpty()){obdResponses++;if(cmd.equals("0100")||cmd.equals("010C"))obdFound=true;}
  }
  report.append(elapsed).append(" ").append(stage).append(" ").append(cmd).append(" => ").append(raw.replace('\r',' ').replace('\n',' ')).append(" | ").append(decoded).append(" | ").append(stag).append('\n');
  if("TIMEOUT".equals(raw)){stopSearch("Нет приглашения ELM; поиск прерван");return;}
  if(searchPass==0&&cmd.equals("010C")&&!obdFound){retrySearchHandshake("Не удалось открыть сеанс ISO 9141-2");return;}
  if(cmd.equals("ATSP3")&&!raw.toUpperCase(Locale.ROOT).contains("OK")){stopSearch("Не удалось выбрать ISO 9141-2");return;}
  if(cmd.equals("A021")){
   if(value<0){if(searchPass==0)retrySearchHandshake("Нет контрольного ответа MUT RPM");else stopSearch("Нет контрольного ответа MUT RPM; поиск прерван");return;}
   if(ENGINE_OFF.equals(searchMode)?value!=0:value<10){stopSearch("Режим двигателя не соответствует выбранному; повтори проверку");return;}
  }
  if(cmd.equals("A02F")&&value!=0){stopSearch(value<0?"Нет контрольного ответа MUT скорости":"Автомобиль движется; поиск прерван");return;}
  if(factoryPulse()&&searchPass>0)acceptPulseSample(cmd,raw,elapsed,stag);
  if(queue.isEmpty()){
   if(searchPass==0){
    if(!obdFound||!searchRpmConfirmed||searchHandshakeReplies<2){retrySearchHandshake("MUT A0 не подтверждён");return;}
    startSearchPass();
   }else if(searchPass<maxPasses())startSearchPass();else{done=true;if(factoryPulse()&&pulseValid==0)failure="Нет согласованных замеров MUT; проверь журнал";}
  }
 }
 // Diagnostic only, not connected to PetrolModel, trip totals or ECU writes.
 // In ROM 88460011 the effective injection accumulator uses 4 us ticks before
 // voltage correction and the nonlinear short-pulse table at 0x3803.
 private static final int[] SHORT_PULSE={143,137,132,126,121,115,110,105,100,95,90,86,81,77,72,68,64,60,57,53,49,46,43,40,37,34,32,29,27,25,23,21,19,18,16,15,13,12,11,10,10,9,8,8,8,7,7,7,7,7,6,6,5,5,4,4,3,3,2,2,1,1,0,0,0,0};
 private static final String[] PULSE_SEQUENCE={"A02F","010C","A079","A029","A02A","A029","A079"};
 private final int[] pulseValues=new int[PULSE_SEQUENCE.length];private int pulseIndex,pulseValid,pulseTotal;private double pulseRpm;private long pulseStart;
 static int voltageCorrectionUs(int a079){return 4*((a079*15+2)/4);}
 static int[] effectivePulseUs(int electrical,int a079){
  // Below the calibrated minimum or at saturation the inversion is not unique.
  if(electrical<=1280||electrical>=65535||(electrical&3)!=0||a079<0||a079>255)return null;
  int target=electrical/4-voltageCorrectionUs(a079)/4,lo=-1,hi=-1;
  for(int n=Math.max(0,target-143);n<=target;n++){
   if(n+(n<=520?SHORT_PULSE[n/8]:0)==target){if(lo<0)lo=n;hi=n;}
  }
  return lo<0?null:new int[]{lo*4,hi*4};
 }
 private void acceptPulseSample(String cmd,String raw,long elapsed,String stag){
  int i=pulseIndex++;
  if(i==0){pulseStart=elapsed;pulseRpm=Double.NaN;}
  if(i==1)pulseRpm=IscActuatorPlan.rpm(raw);
  else pulseValues[i]=IscActuatorPlan.strictA0(cmd,raw);
  if(pulseIndex<PULSE_SEQUENCE.length)return;
  pulseIndex=0;pulseTotal++;
  // Stable bracket does not imply an atomic read; retain all source responses.
  boolean ok=elapsed-pulseStart<=8000&&pulseValues[0]==0&&pulseRpm>=300&&pulseRpm<=2000&&pulseValues[2]>=0&&pulseValues[2]==pulseValues[6]&&pulseValues[3]>=0&&pulseValues[3]==pulseValues[5]&&pulseValues[4]>=0;
  int electrical=ok?pulseValues[3]*256+pulseValues[4]:-1;
  int[] effective=ok?effectivePulseUs(electrical,pulseValues[2]):null;
  if(effective==null){report.append("FACTORY_PULSE rejected: inconsistent, slow, clamped or unavailable sample\n");return;}
  pulseValid++;
  report.append("FACTORY_PULSE phase=").append(phase()).append(" duration_ms=").append(elapsed-pulseStart).append(" rpm=").append(fmt(pulseRpm)).append(" electrical_us=").append(electrical).append(" A079=").append(pulseValues[2]).append(" voltage_correction_us=").append(voltageCorrectionUs(pulseValues[2])).append(" candidate_effective_us=").append(effective[0]).append("..").append(effective[1]).append(" | ").append(stag).append('\n');
 }
 private void setupObd(){queue.clear();Collections.addAll(queue,ElmSpeedProtocol.SETUP);
  queue.add("ATSP"+protocols[index]);queue.add("0100");queue.add("010C");
  stage="OBD-II ATSP"+protocols[index];}
 private void setupA0(){a0=true;queue.clear();queue.add("ATH1");queue.add("ATAL");
  for(String id:A0)queue.add("A0"+id);
  // Repeat the fuel-related reads with STAG snapshots at multiple engine loads.
  // Repeated sampling is appended only after the initial probes succeed.
  stage="MUT-II A0/OBD";
 }
 private void setupMut(){a0=false;mut=true;queue.clear();Collections.addAll(queue,ElmSpeedProtocol.SETUP);
  Collections.addAll(queue,ElmSpeedProtocol.MUT);Collections.addAll(queue,MUT);
  Collections.addAll(queue,"21","29","2A","1A","2C","38","21","29","2A");stage="MUT-II raw";}
 String command(){if(actuator!=null)return actuator.command();if(isc!=null)return isc.command();return done?null:queue.peek();}
 String stage(){if(actuator!=null)return actuator.stage();if(isc!=null)return isc.stage();return searchMode!=null&&searchPass>0?stage+" • "+searchDone+"/"+searchTotal+(shortlist()?" • "+action():""):stage;}
 boolean done(){return actuator!=null?actuator.done():isc!=null?isc.done():done;}
 static String responseHex(String raw,String command,String prefix,int bytes){
  for(String line:raw.toUpperCase(Locale.ROOT).split("[\\r\\n]+")){
   String hex=line.replaceAll("\\s+","");
   if(hex.equals(command)||!hex.matches("[0-9A-F]+"))continue;
   if(hex.startsWith(prefix)&&hex.length()>=prefix.length()+2*bytes)
    return hex.substring(prefix.length());
  }return "";
 }
 static String decodeObd(String cmd,String raw){
  if(!cmd.startsWith("01"))return "";
  int pid=Integer.parseInt(cmd.substring(2),16);
  int n=(pid==0||pid==32||pid==64||pid==96)?4:
   (pid==12||pid==16||pid==34||pid==35||pid==66||pid==68||pid==89||pid==94)?2:1;
  String h=responseHex(raw,cmd,"41"+cmd.substring(2),n);
  if(h.isEmpty())return "";
  int a=Integer.parseInt(h.substring(0,2),16),b=h.length()>=4?Integer.parseInt(h.substring(2,4),16):0;
  double ab=a*256+b;
  switch(pid){
   case 5:case 15:return (a-40)+" C";
   case 6:case 7:return fmt((a-128)*100.0/128)+" %";
   case 10:return (a*3)+" kPa";
   case 11:case 51:return a+" kPa";
   case 12:return fmt(ab/4)+" rpm";
   case 13:return a+" km/h";
   case 16:return fmt(ab/100)+" g/s";
   case 66:return fmt(ab/1000)+" V";
   case 68:return fmt(ab/32768)+" equivalence ratio";
   case 94:return fmt(ab/20)+" L/h";
   case 4:case 17:return fmt(a*100.0/255)+" %";
   default:return "data="+h;
  }
 }
 // Exact reply shape documented by the supplied Car Scanner exchange.
 // Accept the headerless variant as well, but reject echoes, errors, extra bytes,
 // and frames with an invalid ISO 9141 additive checksum.
 static int parseA0(String cmd,String raw){
  if(!cmd.matches("A0[0-9A-F]{2}"))return -1;
  int result=-1;
  for(String line:raw.toUpperCase(Locale.ROOT).replace("\u0000","").split("[\\r\\n]+")){
   String hex=line.replaceAll("\\s+","").replace(">","");
   int value=-1;
   if(hex.matches("E0[0-9A-F]{2}"))value=Integer.parseInt(hex.substring(2),16);
   else if(hex.matches("486B00E0[0-9A-F]{4}")){
    int sum=0;for(int i=0;i<10;i+=2)sum+=Integer.parseInt(hex.substring(i,i+2),16);
    if((sum&255)==Integer.parseInt(hex.substring(10),16))value=Integer.parseInt(hex.substring(8,10),16);
   }
   if(value>=0){if(result>=0&&result!=value)return -1;result=value;}
  }
  return result;
 }
 static String fmt(double v){return String.format(Locale.ROOT,"%.3f",v);}
 void accept(String cmd,String raw,long elapsed,String stag){
  if(actuator!=null){actuator.accept(cmd,raw,elapsed,stag);return;}
  if(isc!=null){isc.accept(cmd,raw,elapsed,stag);return;}
  if(done||!cmd.equals(queue.peek()))return;
  queue.remove();delayMillis=150;
  if(mcd()){acceptMcd(cmd,raw,elapsed,stag);return;}
  if(searchMode!=null){acceptSearch(cmd,raw,elapsed,stag);return;}
  String decoded="";
  if(a0){
   int value=parseA0(cmd,raw);
   if(value>=0){a0Responses++;mutResponses++;decoded="raw_byte="+value;
    if(cmd.equals("A029")){prevIpwHigh=value;prevIpwAt=elapsed;decoded+=" candidate_ipw_ms="+fmt(value*.256);}
    if(cmd.equals("A02A")&&prevIpwHigh>=0&&elapsed-prevIpwAt>=0&&elapsed-prevIpwAt<=4000)
     decoded+=" candidate_ipw_2byte_ms="+fmt((256*prevIpwHigh+value)/1000.0);
    if(cmd.equals("A021"))decoded+=" candidate_rpm="+fmt(value*31.25);
   }else if(cmd.equals("A029"))prevIpwHigh=-1;
  }else if(!mut){
   decoded=decodeObd(cmd,raw);
   if(!decoded.isEmpty()){obdResponses++;if(cmd.equals("0100")||cmd.equals("010C"))obdFound=true;}
  }else if(cmd.length()==2){
   String h=responseHex(raw,cmd,cmd,1);
   if(!h.isEmpty()){mutResponses++;decoded="raw_byte="+Integer.parseInt(h.substring(0,2),16);
    if(cmd.equals("29"))decoded+=" candidate_ipw_ms="+fmt(Integer.parseInt(h.substring(0,2),16)*.256);
    if(cmd.equals("21"))decoded+=" candidate_rpm="+fmt(Integer.parseInt(h.substring(0,2),16)*31.25);
   }
  }
  report.append(elapsed).append(" ").append(stage).append(" ").append(cmd).append(" => ").append(raw.replace('\r',' ').replace('\n',' ')).append(" | ").append(decoded).append(" | ").append(stag).append('\n');
  // Do not keep retrying each raw PID after the slow-init failed.
  if(mut&&cmd.equals("ATSI")&&(raw.toUpperCase(Locale.ROOT).contains("ERROR")||!raw.toUpperCase(Locale.ROOT).contains("OK"))){
   queue.clear();done=true;return;
  }
  if(queue.isEmpty()){
   if(a0){
    if(a0Responses==0){setupMut();return;}
    if(!a0Repeated){a0Repeated=true;for(int i=0;i<8;i++)Collections.addAll(queue,"A029","A02A","A021","A014","A01A");}
    else done=true;
    return;
   }
   if(mut){done=true;return;}
   if(stage.startsWith("OBD-II ATSP")){
    if(obdFound){stage="OBD-II параметры ATSP"+protocols[index];Collections.addAll(queue,OBD);Collections.addAll(queue,"010C","0110","0144","015E","010C","0110","015E");}
    else if(++index<protocols.length)setupObd();else setupMut();
   }else setupA0();
  }
 }
 String report(){if(actuator!=null)return actuator.report();if(isc!=null)return isc.report();if(mcd())return report.toString()+mcdSummary()+"\nMCD valid frames="+mcdFrames+"; complete="+(done&&failure.isEmpty())+"; failure="+failure+"\n";return report.toString()+"\nOBD valid replies="+obdResponses+"; MUT valid replies="+mutResponses+"; MUT A0 valid replies="+a0Responses+"; complete="+(done&&failure.isEmpty())+"\n"+(searchMode==null?"":"SEARCH mode="+searchMode+"; pass="+searchPass+"; attempts="+searchReadAttempts+"; valid="+searchReadReplies+"; failure="+failure+"\n");}
}
