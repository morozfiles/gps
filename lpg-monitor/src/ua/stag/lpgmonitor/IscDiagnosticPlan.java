package ua.stag.lpgmonitor;

import java.util.*;

/**
 * Read-only ISC observer for MR578041 / ROM 88460011. A0 dispatcher at 0x307FE
 * calls 0x1EAD8; table 0x31968 gives the RAM addresses below.
 * No learned-memory reset or actuator write: those requests have not been verified.
 */
final class IscDiagnosticPlan {
 static final String KEY="ISC_KEY_ON", IDLE="ISC_IDLE", LEARN="ISC_LEARN", LOAD="ISC_LOAD";
 static boolean supports(String mode){return KEY.equals(mode)||IDLE.equals(mode)||LEARN.equals(mode)||LOAD.equals(mode);}
 // 16=6077 software position, 25=6C6B drive target, 22=6073 flags,
 // 08/0A=606C/606E high bytes (not full words; third cell is not exposed here).
 private static final String[] READS={"A02F","A021","A010","A022","A016","A025","A008","A00A"};
 private final String mode;
 private final ArrayDeque<String> queue=new ArrayDeque<>();
 private final StringBuilder log=new StringBuilder("ISC MR578041 / ROM 88460011 — read-only A0 observer\n");
 private final int[] data=new int[READS.length];
 private boolean sampling,done,homingSeen,homingEnded;
 private int initialLearn1=-1,initialLearn2=-1;
 private int attempt=1,count,phase,min=999,max=-1,rpmMin=9999,rpmMax=-1,lastFlags=-1,normalCount;
 private final int[] phaseCount=new int[3],phaseSum=new int[3];
 private long first=-1,last=-1,phaseStart=-1,delay=150;
 private String failure="",live="",summary="";
 IscDiagnosticPlan(String mode){
  if(!supports(mode))throw new IllegalArgumentException("ISC mode");
  this.mode=mode;
  log.append("mode=").append(mode).append("\nA016 position (software counter); A025 target; A022 flags; A008/A00A learned high bytes; A021 rpm ×31.25; A010 coolant -40; A02F speed ×2. No actuator or adaptive-memory reset.\n");
  setup();
 }
 private void setup(){queue.clear();sampling=false;Collections.addAll(queue,ElmSpeedProtocol.SETUP);Collections.addAll(queue,"ATSP3","0100","010C","ATH1","ATAL");}
 private void sample(){sampling=true;Arrays.fill(data,-1);Collections.addAll(queue,READS);}
 String command(){return done?null:queue.peek();}
 boolean done(){return done;}
 String failure(){return failure;}
 long delay(){return delay;}
 String stage(){return (sampling?heading()+"\n"+live:"РХХ • подключение MUT-II "+attempt+"/3");}
 private String heading(){
  if(KEY.equals(mode))return "Зажигание включено • двигатель заглушен";
  if(LEARN.equals(mode))return "Обучение ЭБУ • не нажимай газ, оставайся на бензине";
  if(LOAD.equals(mode))return phase==0?"Нагрузка ВЫКЛЮЧЕНА":phase==1?"ВКЛЮЧИ кондиционер или обогрев стекла":"ВЫКЛЮЧИ дополнительную нагрузку";
  return "Прогретый ХХ • нагрузка выключена";
 }
 private long duration(){return KEY.equals(mode)?30000:LEARN.equals(mode)?600000:LOAD.equals(mode)?30000:120000;}
 private static String time(long ms){long s=Math.max(0,ms/1000);return String.format(Locale.ROOT,"%02d:%02d",s/60,s%60);}
 private void stop(String reason){failure=reason;done=true;queue.clear();summary="Проверка прервана: "+reason+(live.isEmpty()?"":"\n"+live);}
 String summary(){return summary.isEmpty()?live:summary;}
 String report(){return log.toString()+"\n"+summary()+"\ncomplete="+(done&&failure.isEmpty())+"; failure="+failure+"\n";}
 private void retry(String reason){
  if(count!=0||attempt>=3){stop(reason);return;}
  log.append("RETRY ").append(reason).append('\n');attempt++;delay=4500;setup();
 }
 private static String state(int flags){
  if((flags&0x20)!=0)return "поиск нуля (0x20)";
  if((flags&0x80)!=0)return "поиск опоры (0x80)";
  if((flags&0x10)!=0)return "цель 80 (0x10)";
  return "без активного флага поиска опоры";
 }
 void accept(String cmd,String raw,long now,String stag){
  if(done||!cmd.equals(queue.peek()))return;
  queue.remove();delay=150;
  int v=cmd.startsWith("A0")?FuelDiagnosticPlan.parseA0(cmd,raw):-1;
  log.append(now).append(' ').append(cmd).append(" => ").append(raw.replace('\r',' ').replace('\n',' ')).append(" | ").append(v).append(" | ").append(stag).append('\n');
  if("TIMEOUT".equals(raw)){stop("Нет ответа ELM");return;}
  if(!sampling){
   if(cmd.equals("ATSP3")&&!raw.toUpperCase(Locale.ROOT).contains("OK")){stop("ISO 9141-2 не выбран");return;}
   if(queue.isEmpty())sample();
   return;
  }
  int i=Arrays.asList(READS).indexOf(cmd);
  if(v<0){retry("Нет достоверного ответа "+cmd);return;}
  data[i]=v;
  if(i==0&&v!=0){stop("Автомобиль не стоит на месте");return;}
  if(i==1&&(KEY.equals(mode)?v!=0:v<13||v>48)){stop(KEY.equals(mode)?"Двигатель должен быть заглушен":"Двигатель не на холостом ходу (400–1500 об/мин)");return;}
  if(!KEY.equals(mode)&&stag.contains("STAG age=")&&stag.contains(" ГАЗ •")){stop("STAG показывает газ; переключись на бензин");return;}
  if(i==2&&!KEY.equals(mode)&&(v-40<80||v-40>(count==0?95:105))){stop("Температура ОЖ "+(v-40)+" °C: начать нужно при 80–95 °C");return;}
  if(!queue.isEmpty())return;
  if(last>=0&&(now<=last||now-last>20000)){stop("Разрыв измерений; повтори тест");return;}
  int rpm=(int)Math.round(data[1]*31.25),temp=data[2]-40,flags=data[3],position=data[4],target=data[5];
  if(position>136||target>136){stop("Положение вне найденного диапазона РХХ: "+position+"/"+target);return;}
  if(first<0){first=now;phaseStart=now;initialLearn1=data[6];initialLearn2=data[7];}
  last=now;count++;
  if((flags&0xA0)!=0)homingSeen=true;
  if(lastFlags>=0&&(lastFlags&0xA0)!=0&&(flags&0xA0)==0)homingEnded=true;
  lastFlags=flags;
  min=Math.min(min,position);max=Math.max(max,position);rpmMin=Math.min(rpmMin,rpm);rpmMax=Math.max(rpmMax,rpm);
  if(rpm>=650&&rpm<=850)normalCount++;
  phaseSum[phase]+=position;phaseCount[phase]++;
  long dt=now-phaseStart;
  live="Время "+time(dt)+" / "+time(duration())+" • "+count+" замеров\n"
   +"РХХ: "+position+" / "+target+" шагов (текущий / целевой)\n"
   +"Обороты: "+rpm+" об/мин • ОЖ: "+temp+" °C • скорость: 0\n"
   +String.format(Locale.ROOT,"Флаги: 0x%02X — %s\nАдаптация (старшие байты): %02X / %02X",flags,state(flags),data[6],data[7]);
  log.append("SAMPLE ").append(live.replace('\n',';')).append('\n');
  if(dt>=duration()){
   if(LOAD.equals(mode)&&phase<2){phase++;phaseStart=now;}
   else{
    done=true;
    summary=(LEARN.equals(mode)?"10 минут наблюдения завершены. Обучение выполняет сам ЭБУ; факт записи адаптации не подтверждён.":KEY.equals(mode)?"Наблюдение при включённом зажигании завершено.":"Проверка завершена.")
     +"\nРХХ: "+min+"–"+max+" шагов; обороты: "+rpmMin+"–"+rpmMax+" об/мин."
     +"\nПоследнее: "+position+" / "+target+" шагов."
     +String.format(Locale.ROOT,"\nАдаптации (старшие байты) до → после: %02X/%02X → %02X/%02X",initialLearn1,initialLearn2,data[6],data[7])
     +"\n"+(homingEnded?"Зафиксирован переход флага поиска опоры в неактивное состояние.":homingSeen?"Флаг поиска опоры наблюдался, завершение не зафиксировано.":"Флаг поиска опоры не наблюдался (мог завершиться до соединения).");
    if(!KEY.equals(mode))summary+="\nОбороты 650–850: "+normalCount+" из "+count+" замеров (без нагрузки — норма 750±100).";
    if(LOAD.equals(mode))summary+=String.format(Locale.ROOT,"\nСредние шаги до / с нагрузкой / после: %.1f / %.1f / %.1f",phaseSum[0]/(double)phaseCount[0],phaseSum[1]/(double)phaseCount[1],phaseSum[2]/(double)phaseCount[2]);
    return;
   }
  }
  sample();
 }
}
