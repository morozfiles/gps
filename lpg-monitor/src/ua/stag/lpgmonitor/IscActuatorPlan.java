package ua.stag.lpgmonitor;

import java.util.*;

/** MR578041 ROM 88460011: A0 dispatcher -> 0x1EAD8.
 * EC..EF read bytes 3..0 of identity at 0xF6A, not bytes 0..3.
 * C3 requests base idle; F3 releases actuator tests, not learned ISC memory.
 */
final class IscActuatorPlan {
 static final String MODE="ISC_SAS", ENTER="A0C3", EXIT="A0F3", RELEASE_REQUIRED="isc_release_required";
 static final long ACTIVE_LIMIT=120000, MAX_CYCLE_AGE=20000;
 static final int PARK=1, LOADS=2, PETROL_MANUAL=4;
 static final String[] ROWS={"ЭБУ / связь MUT","Обороты (цель 700–800)","Температура ОЖ (80–90 °C)","Скорость (0 км/ч)","Дроссель","Селектор P/N (ЭБУ)","Кондиционер (ЭБУ)","Топливо","РХХ — текущие / целевые шаги","Состояние РХХ"};
 private static final String[] ID={"A0EC","A0ED","A0EE","A0EF"};
 private static final int[] MR578041={0x41,0x80,0x57,0x30};
 // A002 switch byte: closed throttle 0x80, P/N 0x20, A/C request 0x10.
 // A000 retained as raw diagnostic data; no unverified clutch/fan bit gates.
 private static final String[] READ={"A02F","010C","A010","A002","A022","A016","A025","A000"};
 private enum Phase {INIT,ID,MONITOR,ENTER,ACTIVE,EXIT,VERIFY,DONE}
 private Phase phase=Phase.INIT;
 private final ArrayDeque<String> q=new ArrayDeque<>();
 private final int[] values=new int[READ.length],ids=new int[4];
 private final long[] stamps=new long[READ.length];
 private final StringBuilder log=new StringBuilder("ISC dashboard MR578041 / ROM 88460011 / EC..EF reverse byte order\nC3 SAS; F3 release; no DTC/adaptation erase.\n");
 private volatile int manual;
 private volatile boolean wantEnter,wantRelease,wantLearn;
 private volatile String stopRequested="";
 private boolean possible,released,ack,observed,fixed,done,idOk;
 private int releaseAttempts,verifyAttempts,stable,missingCycles;
 private long started=-1,lastCycle=-1,delay=150,learningAt=-1,learningLast=-1;
 private boolean learningDone;
 private String failure="",notice="",stag="";
 static final class Snapshot {
  final String[] value;final boolean[] ok;
  final boolean ready,canDisable,confirmed,released,canLearn,learning,learningDone;
  final String status,confirmation,learnText;
  Snapshot(String[] value,boolean[] ok,boolean ready,boolean canDisable,boolean confirmed,boolean released,
           boolean canLearn,boolean learning,boolean learningDone,String status,String confirmation,String learnText){
   this.value=value;this.ok=ok;this.ready=ready;this.canDisable=canDisable;this.confirmed=confirmed;this.released=released;
   this.canLearn=canLearn;this.learning=learning;this.learningDone=learningDone;this.status=status;this.confirmation=confirmation;this.learnText=learnText;
  }
 }
 IscActuatorPlan(){
  Arrays.fill(values,-1);Arrays.fill(ids,-1);Arrays.fill(stamps,-1);
  Collections.addAll(q,ElmSpeedProtocol.SETUP);Collections.addAll(q,"ATSP3","0100","010C","ATH1","ATAL");
 }
 boolean done(){return done;}
 String failure(){return failure;}
 long delay(){return delay;}
 boolean possiblyActive(){return possible;}
 boolean released(){return released;}
 boolean observed(){return observed;}
 void manual(int flags){manual=flags&7;}
 void requestEnter(){wantEnter=true;}
 void requestRelease(){wantRelease=true;wantEnter=false;}
 void requestLearn(){wantLearn=true;}
 void requestStop(String why){stopRequested=why==null||why.isEmpty()?"Закрытие меню":why;}
 void beforeSend(String cmd,long now){
  if(ENTER.equals(cmd)){possible=true;released=false;started=now;observed=false;fixed=false;ack=false;stable=0;releaseAttempts=0;learningAt=-1;learningLast=-1;learningDone=false;}
  log.append(now).append(" SEND ").append(cmd).append('\n');
 }
 // Fresh STAG gas/unknown overrides manual confirmation.
 private boolean petrol(String s){
  if(s.contains("STAG age="))return s.contains(" БЕНЗИН •");
  return (manual&PETROL_MANUAL)!=0;
 }
 private String fuelLabel(String s){
  if(s.contains("STAG age="))return s.contains(" БЕНЗИН •")?"Бензин • STAG":s.contains(" ГАЗ •")?"Газ • STAG":"Не подтверждено • STAG";
  return (manual&PETROL_MANUAL)!=0?"Бензин • вручную":"Нет STAG / подтверждения";
 }
 private boolean manualOk(){return (manual&(PARK|LOADS))==(PARK|LOADS);}
 private boolean allFresh(long now){if(lastCycle<0||now-lastCycle>MAX_CYCLE_AGE)return false;for(int i=0;i<7;i++)if(values[i]<0||stamps[i]<0||now-stamps[i]>MAX_CYCLE_AGE)return false;return true;}
 private boolean basic(long now,boolean calibration){
  if(!idOk||!allFresh(now)||!manualOk()||!petrol(stag))return false;
  int v=values[3],f=values[4];
  return values[0]==0&&values[1]>=450*4&&values[1]<=1300*4
   &&values[2]>=120&&values[2]<=(calibration?130:145)
   &&(v&0xB0)==0xA0&&(f&0xA0)==0&&values[5]<=136&&values[6]<=136;
 }
 private boolean ready(long now){return phase==Phase.MONITOR&&!wantEnter&&!wantRelease&&!wantLearn&&learningAt<0&&basic(now,true)&&(values[4]&4)==0;}
 private void scan(Phase p){phase=p;q.clear();Collections.addAll(q,READ);}
 private void beginRelease(String why){
  wantEnter=false;wantRelease=false;fixed=false;notice=why;log.append("RELEASE ").append(why).append('\n');
  phase=Phase.EXIT;q.clear();q.add(EXIT);stable=0;
 }
 private void finish(String why){
  if(!why.isEmpty())failure=why;
  done=true;phase=Phase.DONE;q.clear();fixed=false;
  if(possible)notice="ОСВОБОЖДЕНИЕ РХХ НЕ ПОДТВЕРЖДЕНО. Заглуши двигатель и выключи зажигание; не продолжай движение.";
  else if(released)notice="РХХ освобождён, ответ F3 и флаг A022 проверены.";
  else notice=why.isEmpty()?"Диагностика завершена":why;
 }
 void transportLost(String reason){if(!done)finish(reason);}
 String command(){
  if(done)return null;
  if(!stopRequested.isEmpty()&&phase!=Phase.EXIT&&phase!=Phase.VERIFY){
   if(possible)beginRelease(stopRequested);else finish("");
  }else if(wantRelease&&phase!=Phase.EXIT&&phase!=Phase.VERIFY){
   wantRelease=false;wantEnter=false;
   if(possible)beginRelease("Отключение пользователем");
   else if(phase==Phase.ENTER){notice="Включение отменено";scan(Phase.MONITOR);}
  }
  if(phase==Phase.ACTIVE&&!manualOk())beginRelease("Ручные условия больше не подтверждены");
  return done?null:q.peek();
 }
 // Recheck manual/fuel/cancel immediately before bytes are sent.
 boolean prepareEnter(long now,String latestStag){
  stag=latestStag;
  if(phase==Phase.ENTER&&!wantRelease&&stopRequested.isEmpty()&&basic(now,true)&&(values[4]&4)==0)return true;
  wantEnter=false;wantRelease=false;
  if(phase==Phase.ENTER){notice="Условия изменились: C3 не отправлен";scan(Phase.MONITOR);}
  return false;
 }
 String stage(){return phase==Phase.INIT?"Подключение ISO 9141-2":phase==Phase.ID?"Проверка идентификатора":phase==Phase.EXIT||phase==Phase.VERIFY?"Освобождение РХХ F3":phase==Phase.ENTER?"Активация SAS C3":phase==Phase.ACTIVE?"Сервисный режим":phase==Phase.DONE?notice:"Чтение параметров РХХ";}
 static int strictA0(String cmd,String raw){
  if(!cmd.matches("A0[0-9A-F]{2}"))return -1;
  int v=-1;
  for(String line:raw.toUpperCase(Locale.ROOT).split("[\\r\\n]+")){
   String h=line.replaceAll("\\s+","");
   if(!h.matches("486B00E0[0-9A-F]{4}"))continue;
   int sum=0;for(int i=0;i<10;i+=2)sum+=Integer.parseInt(h.substring(i,i+2),16);
   if((sum&255)!=Integer.parseInt(h.substring(10,12),16))continue;
   int n=Integer.parseInt(h.substring(8,10),16);
   if(v>=0&&v!=n)return -1;v=n;
  }
  return v;
 }
 static double rpm(String raw){
  double result=Double.NaN;
  for(String line:raw.toUpperCase(Locale.ROOT).split("[\\r\\n]+")){
   String h=line.replaceAll("\\s+","");
   if(!h.matches("486B00410C[0-9A-F]{6}"))continue;
   int sum=0;for(int i=0;i<14;i+=2)sum+=Integer.parseInt(h.substring(i,i+2),16);
   if((sum&255)!=Integer.parseInt(h.substring(14,16),16))continue;
   double n=Integer.parseInt(h.substring(10,14),16)/4.0;
   if(!Double.isNaN(result)&&n!=result)return Double.NaN;result=n;
  }
  return result;
 }
 private String violation(int i,int v){
  if(!manualOk())return "Ручные условия не подтверждены";
  if(!petrol(stag))return "Бензин не подтверждён";
  if(i<7&&v<0)return "Недостоверный ответ "+READ[i];
  if(i==0&&v!=0)return "Автомобиль движется";
  if(i==1&&(v<1800||v>5200))return "Обороты вне защитного диапазона 450–1300";
  if(i==2&&(v<120||v>130))return "Температура вне 80–90 °C";
  if(i==3&&(v&0xB0)!=0xA0)return "Дроссель / P/N / кондиционер";
  if(i==4&&(v&0xA0)!=0)return "Активен поиск опоры";
  if((i==5||i==6)&&v>136)return "Шаги вне диапазона";
  return "";
 }
 void accept(String cmd,String raw,long now,String latestStag){
  if(done||!cmd.equals(q.peek()))return;
  stag=latestStag;q.remove();delay=150;
  log.append(now).append(' ').append(phase).append(' ').append(cmd).append(" => ").append(raw.replace('\r',' ').replace('\n',' ')).append(" | manual=").append(manual).append(" | ").append(stag).append('\n');
  if("TIMEOUT".equals(raw)){transportLost("Нет приглашения ELM; соединение потеряно");return;}
  if(phase==Phase.INIT){
   if(cmd.equals("ATSP3")&&!raw.toUpperCase(Locale.ROOT).contains("OK")){finish("ISO9141-2 не выбрана");return;}
   if(q.isEmpty()){phase=Phase.ID;Collections.addAll(q,ID);}
  }else if(phase==Phase.ID){
   ids[Arrays.asList(ID).indexOf(cmd)]=strictA0(cmd,raw);
   if(q.isEmpty()){
    idOk=Arrays.equals(ids,MR578041);
    log.append("ID RESPONSE EC..EF: ").append(Arrays.toString(ids)).append(" valid=").append(idOk).append('\n');
    if(!idOk)notice="Идентификатор не совпал; доступно только чтение";
    scan(Phase.MONITOR);
   }
  }else if(phase==Phase.ENTER){
   if(strictA0(cmd,raw)!=0){beginRelease("C3: подтверждение не получено");return;}
   ack=true;notice="C3 принят; ожидается подтверждение фиксации";scan(Phase.ACTIVE);
  }else if(phase==Phase.EXIT){
   releaseAttempts++;
   if(strictA0(cmd,raw)!=0){
    if(releaseAttempts<2){q.add(EXIT);return;}
    finish("Нет подтверждения F3");return;
   }
   phase=Phase.VERIFY;verifyAttempts=0;stable=0;q.add("A022");delay=400;
  }else if(phase==Phase.VERIFY){
   int r=strictA0(cmd,raw);verifyAttempts++;
   if(r>=0&&(r&4)==0)stable++;else stable=0;
   if(stable>=2){
    possible=false;released=true;fixed=false;ack=false;wantRelease=false;wantEnter=false;lastCycle=-1;
    notice="Сервисный режим отключён; выход подтверждён ЭБУ";
    if(!stopRequested.isEmpty())finish("");else scan(Phase.MONITOR);
    return;
   }
   if(verifyAttempts>=5){
    if(releaseAttempts<2){beginRelease("Повтор F3: флаг не снят");return;}
    finish("Флаг фиксации не исчез после F3");return;
   }
   q.add("A022");delay=400;
  }else{
   int i=Arrays.asList(READ).indexOf(cmd);
   double n=i==1?rpm(raw)*4:strictA0(cmd,raw);
   int v=Double.isFinite(n)&&n>=0?(int)Math.round(n):-1;values[i]=v;stamps[i]=now;
   if(phase==Phase.ACTIVE){
    String bad=violation(i,v);
    if(!bad.isEmpty()){beginRelease(bad);return;}
    if(now-started>=ACTIVE_LIMIT){beginRelease("Автоматический выход через 120 с");return;}
   }
   if(q.isEmpty()){
    lastCycle=now;boolean fixedNow=values[4]>=0&&(values[4]&4)!=0&&values[5]>=0&&values[5]==values[6];
    if(phase==Phase.MONITOR){
     if(values[0]<0&&values[1]<0&&values[2]<0&&values[3]<0)missingCycles++;else missingCycles=0;
     if(missingCycles>=2){
      missingCycles=0;idOk=false;lastCycle=-1;wantEnter=false;wantLearn=false;learningAt=-1;learningLast=-1;
      Arrays.fill(ids,-1);Arrays.fill(stamps,-1);Arrays.fill(values,-1);
      notice="Нет ответа ЭБУ; повтор подключения и проверки ID";
      phase=Phase.INIT;q.clear();Collections.addAll(q,ElmSpeedProtocol.SETUP);Collections.addAll(q,"ATSP3","0100","010C","ATH1","ATAL");delay=3000;return;
     }
     if(wantLearn){
      wantLearn=false;
      if(basic(now,false)&&(values[4]&4)==0){learningAt=now;learningLast=now;learningDone=false;notice="Начато наблюдение обучения ЭБУ";}
      else notice="Для обучения нужны прогретый мотор, бензин, P, свободный РХХ";
     }
     if(learningAt>=0){
      if(!basic(now,false)||(values[4]&4)!=0||now-learningLast>MAX_CYCLE_AGE){learningAt=-1;learningLast=-1;notice="Наблюдение обучения прервано: условия изменились";}
      else{learningLast=now;if(now-learningAt>=600000){learningAt=-1;learningDone=true;notice="10 минут наблюдения завершены; запись адаптации ЭБУ отдельно не подтверждена";}}
     }
     if(wantEnter){
      wantEnter=false;
      if(basic(now,true)&&(values[4]&4)==0&&learningAt<0){phase=Phase.ENTER;q.add(ENTER);notice="Отправка запроса C3";return;}
      notice="Условия не выполнены: C3 не отправлен";
     }
     scan(Phase.MONITOR);
    }else{
     stable=fixedNow?stable+1:0;fixed=stable>=2;
     if(fixed){observed=true;notice="Калибровочный режим подтверждён ЭБУ";}
     if(!observed&&now-started>30000){beginRelease("Фиксация РХХ не подтверждена");return;}
     if(observed&&!fixedNow){beginRelease("Фиксация РХХ пропала");return;}
     scan(Phase.ACTIVE);
    }
   }
  }
 }
 private String number(int i,long now,String suffix,int subtract){return valid(i,now)?(values[i]-subtract)+suffix:"—";}
 private boolean valid(int i,long now){return !done&&values[i]>=0&&stamps[i]>=0&&now-stamps[i]<=MAX_CYCLE_AGE;}
 Snapshot snapshot(long now){
  boolean[] ok=new boolean[ROWS.length];String[] v=new String[ROWS.length];Arrays.fill(v,"—");
  boolean alive=!done&&phase!=Phase.INIT&&phase!=Phase.ID;
  ok[0]=alive&&idOk;
  v[0]=idOk?(alive?"MR578041":"MR578041 • связь закрыта"):phase==Phase.INIT||phase==Phase.ID?"Проверка…":String.format(Locale.ROOT,"EC..EF %s",Arrays.toString(ids));
  if(valid(1,now)){double rpm=values[1]/4.0;v[1]=String.format(Locale.ROOT,"%.0f об/мин",rpm);ok[1]=rpm>=700&&rpm<=800;}
  v[2]=number(2,now," °C",40);ok[2]=valid(2,now)&&values[2]>=120&&values[2]<=130;
  v[3]=valid(0,now)?values[0]*2+" км/ч":"—";ok[3]=valid(0,now)&&values[0]==0;
  if(valid(3,now)){
   ok[4]=(values[3]&0x80)!=0;v[4]=ok[4]?"Закрыт":"Открыт";
   ok[5]=(values[3]&0x20)!=0;v[5]=ok[5]?"P/N":"Не P/N";
   ok[6]=(values[3]&0x10)==0;v[6]=ok[6]?"Выключен":"Включён";
  }
  v[7]=done?"—":fuelLabel(stag);ok[7]=!done&&petrol(stag);
  if(valid(5,now)&&valid(6,now)){v[8]=values[5]+" / "+values[6]+" шаг.";ok[8]=values[5]<=136&&values[6]<=136&&(phase!=Phase.ACTIVE||values[5]==values[6]);}
  if(valid(4,now)){int f=values[4];boolean homing=(f&0xA0)!=0;boolean locked=(f&4)!=0;ok[9]=!homing&&(phase==Phase.ACTIVE?fixed:!locked);v[9]=(homing?"Поиск опоры":locked?"Базовый режим":"Свободен")+String.format(Locale.ROOT," • %02X",f);}
  boolean confirmed=phase==Phase.ACTIVE&&ack&&fixed&&allFresh(now)&&basic(now,true)&&!wantRelease&&stopRequested.isEmpty();
  String status=(phase==Phase.MONITOR?(ready(now)?"Готов к включению":"Чтение параметров • ожидание условий"):stage())+(notice.isEmpty()?"":" • "+notice);
  if(phase==Phase.ACTIVE)status+=" • "+Math.max(0,(ACTIVE_LIMIT-(now-started))/1000)+" с до выхода";
  String confirm=confirmed?"КАЛИБРОВОЧНЫЙ РЕЖИМ ПОДТВЕРЖДЁН ЭБУ":possible?(phase==Phase.DONE?"ВЫХОД НЕ ПОДТВЕРЖДЁН — ВЫКЛЮЧИ ЗАЖИГАНИЕ":"Ожидание подтверждения / освобождения РХХ"):released?"СЕРВИСНЫЙ РЕЖИМ ОТКЛЮЧЁН • ЭБУ подтвердил выход":"Калибровочный режим не включён";
  long secs=learningAt<0?0:Math.min(600,(now-learningAt)/1000);
  String learn=learningDone?"10 минут завершены — запись адаптаций не проверена":learningAt>=0?String.format(Locale.ROOT,"Обучение: %02d:%02d / 10:00",secs/60,secs%60):"Обучение ЭБУ: не запущено";
  return new Snapshot(v,ok,ready(now),!done&&phase!=Phase.EXIT&&phase!=Phase.VERIFY&&(possible||phase==Phase.ENTER||wantEnter),confirmed,released,
   phase==Phase.MONITOR&&!wantEnter&&!wantLearn&&learningAt<0&&basic(now,false)&&(values[4]&4)==0,learningAt>=0,learningDone,status,confirm,learn);
 }
 String summary(){return notice+(observed?"\nФиксация РХХ наблюдалась.":"")+(learningDone?"\n10 минут наблюдения завершены.":"");}
 String report(){return log.toString()+"\n"+summary()+"\nactivation_pending="+possible+"; activation_ack="+ack+"; fixed_observed="+observed+"; release_verified="+released+"; failure="+failure+"\n";}
}
