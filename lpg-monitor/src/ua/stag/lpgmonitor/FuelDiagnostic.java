package ua.stag.lpgmonitor;
import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

final class FuelDiagnostic {
 interface Progress {void update(String state);}
 interface IscProgress {void update(IscActuatorPlan.Snapshot snapshot);}
 interface Finished {void done(JournalExport.Saved saved,String error,String summary);}
 private final Context ctx;private final String mac,transport,searchMode;
 private final Progress progress;private final Finished finished;
 private volatile boolean cancelled;
 private volatile FuelDiagnosticPlan currentPlan;
 private volatile int iscManual;
 private volatile IscProgress iscProgress;
 void setIscProgress(IscProgress p){iscProgress=p;}
 synchronized void setIscManual(int flags){iscManual=flags;FuelDiagnosticPlan p=currentPlan;if(p!=null)p.iscManual(flags);}
 void iscEnter(){FuelDiagnosticPlan p=currentPlan;if(p!=null)p.iscEnter();}
 void iscRelease(){FuelDiagnosticPlan p=currentPlan;if(p!=null)p.iscRelease();}
 void iscLearn(){FuelDiagnosticPlan p=currentPlan;if(p!=null)p.iscLearn();}
 FuelDiagnostic(Context context,String mac,String transport,Progress progress,Finished finished){
  this(context,mac,transport,null,progress,finished);
 }
 FuelDiagnostic(Context context,String mac,String transport,String searchMode,Progress progress,Finished finished){
  ctx=context.getApplicationContext();this.mac=mac;this.transport=transport;this.searchMode=searchMode;this.progress=progress;this.finished=finished;
 }
 void cancel(){cancelled=true;FuelDiagnosticPlan p=currentPlan;if(p!=null)p.requestStop("Завершение пользователем");}
 void start(){new Thread(this::run,"LPG-fuel-diagnostic").start();}
 // Same read-only navigator ownership check as speed service. Fail closed.
 private boolean navigatorInactive(){
  java.lang.Process p=null;
  try{
   p=new ProcessBuilder("su","-c","dumpsys activity services ua.obdgps.nav.fyt7870; echo LPG_ACTIVITY_SPLIT; dumpsys activity activities").redirectErrorStream(true).start();
   final java.lang.Process proc=p;ByteArrayOutputStream out=new ByteArrayOutputStream();
   Thread drain=new Thread(()->{try(InputStream in=proc.getInputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>2000000)return;out.write(b,0,n);}}catch(IOException ignored){}});
   drain.start();if(!p.waitFor(2500,TimeUnit.MILLISECONDS)||p.exitValue()!=0)return false;
   drain.join(500);if(drain.isAlive())return false;
   String s=out.toString("UTF-8");
   if(!s.contains("LPG_ACTIVITY_SPLIT")||!s.contains("ACTIVITY MANAGER SERVICES")||!s.contains("ACTIVITY MANAGER ACTIVITIES"))return false;
   for(String line:s.split("\\r?\\n"))if(line.contains("ua.obdgps.nav.fyt7870")&&
     ((line.contains("ServiceRecord")&&line.contains("NavService"))||line.contains("ResumedActivity")||line.contains("topResumedActivity")))return false;
   return true;
  }catch(Exception e){return false;}finally{if(p!=null&&p.isAlive())p.destroyForcibly();}
 }
 private void run(){
  HandlerThread ht=null;Handler h=null;DirectObd[] direct={null};FuelDiagnosticPlan plan=new FuelDiagnosticPlan(searchMode);synchronized(this){currentPlan=plan;plan.iscManual(iscManual);}String error="";JournalExport.Saved saved=null;
  try{
   long until=SystemClock.elapsedRealtime()+12000;
   while(ObdMonitorService.active&&!ObdMonitorService.diagnosticReleased&&!cancelled&&SystemClock.elapsedRealtime()<until)Thread.sleep(100);
   if(cancelled)throw new IOException("Проверка остановлена");
   if(ObdMonitorService.active&&!ObdMonitorService.diagnosticReleased)throw new IOException("Vgate не освобождён");
   if(!navigatorInactive())throw new IOException("Закрой навигатор полностью; доступ к Vgate не подтверждён");
   ht=new HandlerThread("LPG-diagnostic-transport");ht.start();h=new Handler(ht.getLooper());
   CountDownLatch opened=new CountDownLatch(1);
   h.post(()->{try{direct[0]=new DirectObd(ctx,new Handler(Looper.myLooper()));direct[0].startDiagnostic(mac,transport,plan);}finally{opened.countDown();}});
   if(!opened.await(5,TimeUnit.SECONDS))throw new IOException("Не удалось запустить Vgate");
   long deadline=SystemClock.elapsedRealtime()+(searchMode==null?240000:(plan.guided()||plan.live())?320000:plan.mcd()?150000:plan.actuator()?1800000:plan.isc()?720000:540000),nextCheck=0;
   while(!cancelled&&SystemClock.elapsedRealtime()<deadline){
    final String[] state={""};final boolean[] closed={false};final IscActuatorPlan.Snapshot[] isc={null};CountDownLatch snapshot=new CountDownLatch(1);
    h.post(()->{try{state[0]=direct[0].state();closed[0]=direct[0].isClosed();if(plan.actuator())isc[0]=plan.iscSnapshot(SystemClock.elapsedRealtime());}finally{snapshot.countDown();}});
    if(!snapshot.await(3,TimeUnit.SECONDS))throw new IOException("Транспорт не отвечает");
    progress.update(state[0]);
    if(iscProgress!=null&&isc[0]!=null)iscProgress.update(isc[0]);
    if(closed[0]){if(!plan.failure().isEmpty())error=plan.failure();else if(!plan.done())error=state[0];break;}
    long now=SystemClock.elapsedRealtime();
    if(now>=nextCheck){if(!navigatorInactive())throw new IOException("Навигатор запущен или его состояние неизвестно; Vgate освобождён");nextCheck=now+2500;}
    PowerManager pm=ctx.getSystemService(PowerManager.class);
    if(pm!=null&&!pm.isInteractive())throw new IOException("Магнитола перешла в сон");
    Thread.sleep(250);
   }
   if(cancelled)error="Проверка остановлена";
   else if(!plan.failure().isEmpty()&&error.isEmpty())error=plan.failure();
   else if(!plan.done()&&error.isEmpty())error="Истекло время диагностики";
  }catch(Exception e){error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
  finally{
   if(h!=null&&plan.actuator()){
    String reason=error.isEmpty()?"Завершение диагностики":error;
    // On cancellation, deadline, sleep or navigation conflict, release first
    // on the same serialized transport; never start a second SAS request.
    plan.requestStop(reason);
    final Handler finishHandler=h;
    h.post(()->{if(direct[0]!=null)direct[0].stopDiagnostic(reason);});
    long stopDeadline=SystemClock.elapsedRealtime()+18000;
    try{
     while(SystemClock.elapsedRealtime()<stopDeadline){
      CountDownLatch snap=new CountDownLatch(1);boolean[] closedState={false};
      finishHandler.post(()->{try{closedState[0]=direct[0]==null||direct[0].isClosed();if(iscProgress!=null)iscProgress.update(plan.iscSnapshot(SystemClock.elapsedRealtime()));}finally{snap.countDown();}});
      if(!snap.await(1000,TimeUnit.MILLISECONDS)||closedState[0])break;
      progress.update("Освобождение РХХ — дождись подтверждения; если связь пропала, заглуши двигатель");
      Thread.sleep(200);
     }
    }catch(InterruptedException ignored){}
   }
   if(h!=null){CountDownLatch closed=new CountDownLatch(1);h.post(()->{try{if(direct[0]!=null)direct[0].close();}finally{closed.countDown();}});try{closed.await(5,TimeUnit.SECONDS);}catch(InterruptedException ignored){}}
   if(ht!=null){ht.quitSafely();try{ht.join(2000);}catch(InterruptedException ignored){}}
   if(plan.actuator()&&iscProgress!=null)iscProgress.update(plan.iscSnapshot(SystemClock.elapsedRealtime()));
   if(plan.actuator()&&plan.releasePending()){
    error+=(error.isEmpty()?"":"; ")+"ОСВОБОЖДЕНИЕ РХХ НЕ ПОДТВЕРЖДЕНО. Заглуши двигатель, выключи зажигание, не продолжай движение.";
   }else if(plan.actuator()&&!plan.failure().isEmpty()&&error.isEmpty())error=plan.failure();
   ObdMonitorService.releaseDiagnostic();
   try(FileOutputStream out=ctx.openFileOutput("fuel-diagnostic.txt",Context.MODE_PRIVATE)){
    out.write((plan.report()+"\nRESULT="+error+"\n").getBytes(StandardCharsets.UTF_8));
   }catch(Exception e){error+="; запись журнала не удалась";}
   try{saved=JournalExport.save(ctx,"fuel-diagnostic.txt",searchMode==null?"OBD-MUT-fuel":plan.live()?"MCD-live":plan.guided()?"MCD-run":plan.mcd()?"MCD-off":plan.isc()?"OBD-"+searchMode:"OBD-MUT-search-"+searchMode);}catch(Exception e){error+="; экспорт TXT: "+e.getMessage();}
   finished.done(saved,error,plan.summary());
  }
 }
}
