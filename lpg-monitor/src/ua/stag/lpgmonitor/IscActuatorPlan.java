package ua.stag.lpgmonitor;

import java.util.*;

/** MR578041, ROM 88460011: A0 maps to native handler at 0x307FE.
 * C3 at 0x1EBB4 sets 6D98 bit 0x40 and timer 66EA=FFFF.
 * 0xF708 forces 68B4 bits 0x1800; 0x1997C -> 0x19A34 sets 6072 bit 4.
 * F3 at 0x1ED82 calls 0x1EFB8; clears actuator flags and timer, not learned ISC RAM.
 * Test no.30 is base idle adjustment, not an adaptation reset.
 */
final class IscActuatorPlan {
 static final String MODE="ISC_SAS";
 static final String ENTER="A0C3", EXIT="A0F3", RELEASE_REQUIRED="isc_release_required";
 static final long ACTIVE_LIMIT=120000;
 private static final String[] ID={"A0EC","A0ED","A0EE","A0EF"};
 private static final int[] MR578041={0x30,0x57,0x80,0x41};
 private static final String[] READ={"A02F","010C","A010","A002","A000","A022","A016","A025"};
 private final ArrayDeque<String> q=new ArrayDeque<>();
 private final StringBuilder log=new StringBuilder("ISC ACTUATOR 30 / MR578041 / ROM 88460011\nC3 SAS request only; F3 release; no DTC/adaptation erase.\n");
 private final int[] values=new int[READ.length];
 private enum Phase {INIT,ID,PRE,ENTER,ACTIVE,EXIT,VERIFY,DONE}
 private Phase phase=Phase.INIT;
 private volatile String stopRequested="";
 private boolean possiblyActive,released,enterAcknowledged,observed,done;
 private int releaseAttempts,verifyAttempts,stable,count;
 private long start=-1,delay=150;
 private String failure="",live="",summary="";
 IscActuatorPlan(){
  Collections.addAll(q,ElmSpeedProtocol.SETUP);
  Collections.addAll(q,"ATSP3","0100","010C","ATH1","ATAL");
 }
 boolean done(){return done;}
 String failure(){return failure;}
 String summary(){return summary.isEmpty()?live:summary;}
 long delay(){return delay;}
 boolean possiblyActive(){return possiblyActive&&!released;}
 boolean released(){return released;}
 boolean observed(){return observed;}
 void requestStop(String why){if(stopRequested.isEmpty())stopRequested=why==null||why.isEmpty()?"Остановка пользователем":why;}
 void beforeSend(String cmd,long now){
  if(ENTER.equals(cmd)){possiblyActive=true;start=now;}
  log.append(now).append(" SEND ").append(cmd).append('\n');
 }
 String stage(){
  switch(phase){
   case INIT:return "Подключение ISO 9141-2";
   case ID:return "Проверка идентификатора MR578041";
   case PRE:return "Проверка условий до активации\n"+live;
   case ENTER:return "Запрос базового ХХ C3; пока не регулируй";
   case ACTIVE:return live;
   case EXIT:case VERIFY:return "Освобождение РХХ F3 — дождись подтверждения";
   default:return summary();
  }
 }
 String command(){
  if(!done&&!stopRequested.isEmpty()&&phase!=Phase.EXIT&&phase!=Phase.VERIFY){
   if(possiblyActive)beginRelease(stopRequested);else finish(stopRequested);
  }
  return done?null:q.peek();
 }
 private void readCycle(Phase next){phase=next;Arrays.fill(values,-1);q.clear();Collections.addAll(q,READ);}
 private void beginRelease(String why){
  if(done)return;
  if(!why.isEmpty()&&failure.isEmpty())failure=why;
  q.clear();phase=Phase.EXIT;q.add(EXIT);
 }
 private void finish(String why){
  if(!why.isEmpty()&&failure.isEmpty())failure=why;
  phase=Phase.DONE;done=true;q.clear();
  if(possiblyActive&&!released)summary="ОСВОБОЖДЕНИЕ РХХ НЕ ПОДТВЕРЖДЕНО. Заглуши двигатель, выключи зажигание; не продолжай движение.";
  else if(released)summary="РХХ освобождён: ответ F3 и два чтения A022 без флага 0x04. "+(observed?"Фиксация РХХ наблюдалась.":"Фиксация РХХ не подтверждена.");
  else summary="Принудительный режим не запускался.";
  if(!live.isEmpty())summary+="\n"+live;
 }
 void transportLost(String reason){if(!done)finish(reason);}
 String report(){return log.toString()+"\n"+summary()+"\nactivation_sent="+possiblyActive+"; activation_ack="+enterAcknowledged+"; fixed_observed="+observed+"; release_verified="+released+"; failure="+failure+"\n";}
 // Require actual checksum-validated response from this target, not merely 'OK' or echo.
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
 // ISO9141 mode 01 PID 0C, headers on, RPM = word/4.0.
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
 private void bad(String why){if(possiblyActive)beginRelease(why);else finish(why);}
 private boolean petrol(String stag){return stag.contains("STAG age=")&&stag.contains(" БЕНЗИН •");}
 private boolean conditions(int i,int v,String stag){
  if(!petrol(stag)){bad("Нет свежего подтверждения STAG: бензин");return false;}
  if(i==0&&v!=0){bad("Скорость не равна нулю");return false;}
  if(i==1&&(v<450*4||v>1300*4)){bad("Обороты вне защитного диапазона 450–1300");return false;}
  if(i==2&&(v<120||v>130)){bad("ОЖ "+(v-40)+" °C: для регулировки нужно 80–90 °C");return false;}
  // MUT switch byte 02: 0x80 closed throttle, 0x20 P/N, 0x10 A/C request.
  // P versus N and parking brake must be confirmed by the driver.
  if(i==3&&((v&0xA0)!=0xA0||(v&0x10)!=0)){bad(String.format(Locale.ROOT,"Не подтверждены P/N, закрытый дроссель, A/C OFF (02=%02X)",v));return false;}
  // MUT switch byte 00: 0x20 compressor clutch candidate; reject active.
  if(i==4&&(v&0x20)!=0){bad("Сигнал муфты кондиционера активен");return false;}
  if(i==5&&phase==Phase.PRE&&(v&0xA4)!=0){bad("Уже активен поиск опоры или базовый режим; сначала выключи зажигание");return false;}
  if(i==5&&phase==Phase.ACTIVE&&(v&0xA0)!=0){bad("Начался поиск опоры; прекращаю");return false;}
  if(i>=6&&v>136){bad("Шаги вне диапазона 0–136");return false;}
  return true;
 }
 void accept(String cmd,String raw,long now,String stag){
  if(done||!cmd.equals(q.peek()))return;
  q.remove();delay=150;
  log.append(now).append(' ').append(phase).append(' ').append(cmd).append(" => ").append(raw.replace('\r',' ').replace('\n',' ')).append(" | ").append(stag).append('\n');
  if("TIMEOUT".equals(raw)){transportLost("Нет приглашения ELM; соединение потеряно");return;}
  if(phase==Phase.INIT){
   if(cmd.equals("ATSP3")&&!raw.toUpperCase(Locale.ROOT).contains("OK")){finish("ISO9141-2 не выбрана");return;}
   if(q.isEmpty()){phase=Phase.ID;Collections.addAll(q,ID);}
  }else if(phase==Phase.ID){
   int i=Arrays.asList(ID).indexOf(cmd),v=strictA0(cmd,raw);
   if(v!=MR578041[i]){finish("Идентификатор ЭБУ не совпал с MR578041: "+cmd+"="+v+"; режим заблокирован");return;}
   if(q.isEmpty())readCycle(Phase.PRE);
  }else if(phase==Phase.ENTER){
   int v=strictA0(cmd,raw);
   if(v!=0){beginRelease("Нет подтверждения C3");return;}
   enterAcknowledged=true;readCycle(Phase.ACTIVE);
  }else if(phase==Phase.EXIT){
   releaseAttempts++;
   if(strictA0(cmd,raw)!=0){
    if(releaseAttempts<2){q.add(EXIT);return;}
    finish("Нет подтверждения F3");return;
   }
   phase=Phase.VERIFY;verifyAttempts=0;stable=0;q.add("A022");delay=400;
  }else if(phase==Phase.VERIFY){
   int r=strictA0(cmd,raw);verifyAttempts++;
   if(r<0){if(releaseAttempts<2){beginRelease("Нет ответа проверки после F3");return;}finish("РХХ не удалось проверить после F3");return;}
   if((r&4)==0){
    stable++;
    if(stable>=2){released=true;finish("");return;}
   }else stable=0;
   if(verifyAttempts>=5){if(releaseAttempts<2){beginRelease("Флаг фиксации не исчез");return;}finish("Флаг фиксации не исчез после F3");return;}
   q.add("A022");delay=400;
  }else {
   int i=Arrays.asList(READ).indexOf(cmd);
   double n=i==1?rpm(raw)*4:strictA0(cmd,raw);
   if(!Double.isFinite(n)||n<0){bad("Недостоверный ответ "+cmd);return;}
   int v=(int)Math.round(n);values[i]=v;
   if(!conditions(i,v,stag))return;
   if(phase==Phase.ACTIVE&&now-start>=ACTIVE_LIMIT){beginRelease("");return;}
   if(q.isEmpty()){
    int flags=values[5],position=values[6],target=values[7];double r=values[1]/4.0;
    boolean fixed=(flags&4)!=0&&position==target;
    live=String.format(Locale.ROOT,"Обороты %.0f / 750 ± 50 • ОЖ %d°C\nРХХ %d / %d шагов • флаг %02X\nP/N, дроссель закрыт, A/C OFF, 0 км/ч, бензин",r,values[2]-40,position,target,flags);
    if(phase==Phase.PRE){
     live+="\nУсловия проверены; включаю SAS";phase=Phase.ENTER;q.add(ENTER);
    }else{
     count++;
     stable=fixed?stable+1:0;
     if(stable>=2){
      observed=true;
      live+="\nФИКСАЦИЯ ПОДТВЕРЖДЕНА. "+(r>=700&&r<=800?"Норма — винт не трогай":"Проверь базовый ХХ; при необходимости регулируй SAS");
     }else live+="\nНе регулируй — ожидание подтверждения фиксации";
     live+="\nДо автоматического выхода: "+Math.max(0,(ACTIVE_LIMIT-(now-start))/1000)+" с";
     if(!observed&&now-start>25000){beginRelease("Не подтверждена фиксация РХХ");return;}
     if(observed&&!fixed){beginRelease("Фиксация РХХ пропала");return;}
     readCycle(Phase.ACTIVE);
    }
   }
  }
  if(!stopRequested.isEmpty()&&phase!=Phase.EXIT&&phase!=Phase.VERIFY&&!done){
   if(possiblyActive)beginRelease(stopRequested);else finish(stopRequested);
  }
 }
}
