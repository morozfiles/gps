package ua.stag.lpgmonitor;
import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class StagMonitorService extends Service {
 static volatile boolean active=false;
 static final String STOP="STOP_STAG",CHANNEL="lpg_stag",JOURNAL="last-stag.txt";
 static final String RECONNECT="RECONNECT_STAG";
 private volatile boolean reconnect;
 private java.lang.Process finishing;
 private Thread finishingData,finishingStatus;
 private boolean finished(){
  return ResumePolicy.localClosed(finishing==null||!finishing.isAlive(),
   finishingData!=null&&finishingData.isAlive(),finishingStatus!=null&&finishingStatus.isAlive());
 }
 private volatile boolean stop,ready,broken,paused;
 private boolean restartRequested;
 private long retryDeadline;
 private int connectionAttempt;
 private volatile long wakeGeneration,sessionGeneration;
 private volatile boolean sessionRunning;
 private PowerManager.WakeLock cleanupWake;
 private boolean receiverRegistered;
 private boolean localExitVerified;
 private volatile String releaseState="";
 private final StringBuilder releaseLog=new StringBuilder();
 private final BroadcastReceiver screen=new BroadcastReceiver(){public void onReceive(Context c,Intent i){
  if(Intent.ACTION_SCREEN_OFF.equals(i.getAction())){paused=true;wakeGeneration++;if(sessionRunning)holdCleanupWake();finishJourneyOnSleep();}
  else if(Intent.ACTION_SCREEN_ON.equals(i.getAction())){paused=false;wakeGeneration++;}
 }};
 private synchronized void holdCleanupWake(){
  try{if(cleanupWake==null){PowerManager pm=getSystemService(PowerManager.class);if(pm==null)return;cleanupWake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"LPG:STAG-teardown");cleanupWake.setReferenceCounted(false);}
   if(!cleanupWake.isHeld())cleanupWake.acquire(ResumePolicy.CLEANUP_WAKE_MS);
  }catch(RuntimeException ignored){}
 }
 private synchronized void releaseCleanupWake(){try{if(cleanupWake!=null&&cleanupWake.isHeld())cleanupWake.release();}catch(RuntimeException ignored){}}
 private boolean interactive(){PowerManager pm=getSystemService(PowerManager.class);return pm!=null&&pm.isInteractive();}
 private static long sleepClock(){return SystemClock.elapsedRealtime()-SystemClock.uptimeMillis();}
 private double saved(String key){double v=Double.longBitsToDouble(prefs.getLong(key,0));return Double.isFinite(v)&&v>=0?v:0;}
 private void restoreTotals(){FuelModel.Total t=model.total;t.exposure=saved("stag_exposure");t.seconds=saved("stag_seconds");t.gapSeconds=saved("stag_gaps");t.gasSeconds=saved("stag_gas_seconds");t.frames=Math.max(0,prefs.getInt("stag_frames",0));trip.exposure=saved("trip_exposure");trip.metres=saved("trip_metres");trip.seconds=saved("trip_seconds");trip.uncovered=saved("trip_uncovered");model.discontinuity();trip.discontinuity();}
 private volatile String bridgeStatus="";
 private volatile java.lang.Process bridge;
 private Thread worker;
 private final ArrayBlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(16);
 private final FuelModel.Accumulator model=new FuelModel.Accumulator();
 private final TripFuel trip=new TripFuel();
 private final BarAverage bar=new BarAverage(),petrolBar=new BarAverage();
 private final TripCost journey=new TripCost();
 private final FuelTotals totals=new FuelTotals();
 private long totalsGeneration;
 static boolean resetFuelTotals(SharedPreferences prefs){
  synchronized(BAR_LOCK){
   return prefs.edit().putLong("fuel_totals_generation",prefs.getLong("fuel_totals_generation",0)+1)
    .putLong("fuel_total_gas",0).putLong("fuel_total_petrol",0).commit();
  }
 }
 private void syncFuelTotalsReset(){
  long generation=prefs.getLong("fuel_totals_generation",0);
  if(generation!=totalsGeneration){totals.reset();totalsGeneration=generation;}
 }
 private void writeJourney(SharedPreferences.Editor e){
  e.putBoolean("journey_started",journey.started).putBoolean("journey_running",journey.running)
   .putBoolean("journey_partial",journey.partial).putLong("journey_gas",Double.doubleToLongBits(journey.gas))
   .putLong("journey_petrol",Double.doubleToLongBits(journey.petrol))
   .putLong("journey_gp",Double.doubleToLongBits(journey.gasPrice))
   .putLong("journey_pp",Double.doubleToLongBits(journey.petrolPrice))
   .putInt("journey_boot",BootStart.boot(this));
 }
 static double savedJourneyCost(SharedPreferences p){
  synchronized(BAR_LOCK){
   return TripCost.cost(p.getBoolean("journey_started",false),
    Double.longBitsToDouble(p.getLong("journey_gas",0)),
    Double.longBitsToDouble(p.getLong("journey_petrol",0)),
    Double.longBitsToDouble(p.getLong("journey_gp",0)),
    Double.longBitsToDouble(p.getLong("journey_pp",0)));
  }
 }
 private void finishJourneyOnSleep(){
  synchronized(BAR_LOCK){
   if(journey.running){journey.gap();journey.finish();SharedPreferences.Editor e=prefs.edit();writeJourney(e);e.commit();}
  }
 }
 private String rateSource="";
 private double petrolRate=Double.NaN,gasRate=Double.NaN;
 private int fuelMode,engineRpm,trayFuel=10;
 // UI reset and service persistence share a lock. A frame already in flight
 // must never restore the erased totals from the previous period.
 static final Object BAR_LOCK=new Object();
 // Both displays read exactly the same published 48-hour totals.
 static double savedAverage(SharedPreferences prefs,double coefficient){
  synchronized(BAR_LOCK){
   if(prefs.getInt("bar_calc_version",0)!=BarAverage.VERSION)return Double.NaN;
   return BarAverage.mean(System.currentTimeMillis(),prefs.getLong("bar_period_start",0),
    prefs.getLong("bar_block_count",0),
    Double.longBitsToDouble(prefs.getLong("bar_volume",0)),
    Double.longBitsToDouble(prefs.getLong("bar_distance",0)),coefficient);
  }
 }
 static double savedPetrolAverage(SharedPreferences prefs,double multiplier){
  synchronized(BAR_LOCK){
   if(prefs.getInt("petrol_calc_version",0)!=BarAverage.PETROL_VERSION)return Double.NaN;
   return BarAverage.mean(System.currentTimeMillis(),prefs.getLong("petrol_period_start",0),
    prefs.getLong("petrol_block_count",0),
    Double.longBitsToDouble(prefs.getLong("petrol_volume",0)),
    Double.longBitsToDouble(prefs.getLong("petrol_distance",0)),
    FuelModel.DEFAULT_COEFFICIENT*PetrolModel.multiplier(multiplier));
  }
 }
 private long barGeneration;
 static boolean resetAverage(SharedPreferences prefs){
  synchronized(BAR_LOCK){
   long generation=prefs.getLong("bar_reset_generation",0)+1;
   return prefs.edit().putLong("bar_reset_generation",generation)
    .putInt("bar_calc_version",BarAverage.VERSION)
    .putLong("bar_period_start",System.currentTimeMillis()).putLong("bar_block_count",0)
    .putLong("bar_volume",0).putLong("bar_distance",0)
    .putLong("bar_partial_volume",0).putLong("bar_partial_distance",0)
    .putLong("bar_partial_ms",0).putLong("bar_idle_at",0)
    .putInt("petrol_calc_version",BarAverage.PETROL_VERSION)
    .putLong("petrol_period_start",System.currentTimeMillis()).putLong("petrol_block_count",0)
    .putLong("petrol_volume",0).putLong("petrol_distance",0)
    .putLong("petrol_partial_volume",0).putLong("petrol_partial_distance",0).putLong("petrol_partial_ms",0)
    .putLong("fuel_totals_generation",prefs.getLong("fuel_totals_generation",0)+1)
    .putLong("fuel_total_gas",0).putLong("fuel_total_petrol",0).commit();
  }
 }
 // Called with BAR_LOCK held, before any mutation or publication.
 private void syncBarReset(){
  long generation=prefs.getLong("bar_reset_generation",0);
  if(generation!=barGeneration){
   bar.reset(prefs.getLong("bar_period_start",0));
   petrolBar.reset(prefs.getLong("petrol_period_start",0));
   barGeneration=generation;
  }
 }
 private android.content.SharedPreferences prefs;
 private Set<String> initialUsb;
 private long lastFrame,lastDurableWrite,bootReadyAt;
 private String latest="";
 private double rate=Double.NaN;
 private String stopReason="Остановлено пользователем";
 private Set<String> usb(){try{UsbManager m=getSystemService(UsbManager.class);if(m==null)return null;Set<String> a=new HashSet<>();for(UsbDevice d:m.getDeviceList().values())a.add(d.getDeviceName()+":"+d.getVendorId()+":"+d.getProductId());return a;}catch(Exception e){return null;}}
 private void guard()throws IOException{
  if(stop||!prefs.getBoolean("resume_requested",false))throw new InterruptedIOException("STOP");
  if(reconnect)throw new InterruptedIOException("Переподключение STAG");
  if(!interactive()||wakeGeneration!=sessionGeneration)throw new InterruptedIOException("Сон/пробуждение магнитолы");
  Set<String> current=usb();
  if(initialUsb==null||current==null||!current.containsAll(initialUsb))throw new IOException("USB изменился — STAG остановлен");
  if(broken)throw new IOException("Поток STAG закрыт");
 }
 @Override public void onCreate(){super.onCreate();prefs=getSharedPreferences("lpg",0);getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Фоновое чтение STAG",NotificationManager.IMPORTANCE_LOW));}
 @Override public int onStartCommand(Intent intent,int flags,int id){
  if(intent!=null&&STOP.equals(intent.getAction())){
   prefs.edit().putBoolean("resume_requested",false).putBoolean("resume_speed",false) .putLong("stag_retry_at",0).putLong("stag_at",0).putString("stag_state","Отключение STAG • проверка Bluetooth").commit();restartRequested=false;stop=true;
   stopService(new Intent(this,ObdMonitorService.class));if(!active)stopSelf();return START_NOT_STICKY;
  }
  if(!prefs.getBoolean("resume_requested",false)){stopSelf();return START_NOT_STICKY;}
  if(active){
   if(stop)restartRequested=true;
   else if(intent!=null&&RECONNECT.equals(intent.getAction()))reconnect=true;
   return START_STICKY;
  }
  reconnect=false;
  BootStart.prepareUpdate(this,prefs,false);
  if(!prefs.getBoolean("resume_requested",false)){stopSelf();return START_NOT_STICKY;}
  restartRequested=false;
  retryDeadline=0;connectionAttempt=0;bootReadyAt=0;
  restoreTotals();
  trayFuel=OverlayText.selectedFuel(prefs.getInt("bar_selected_fuel",10),0,false,Double.NaN);
  KloPrices.refresh(prefs);
  synchronized(BAR_LOCK){
   journey.restore(prefs.getBoolean("journey_started",false),prefs.getBoolean("journey_running",false),
    prefs.getBoolean("journey_partial",false),saved("journey_gas"),saved("journey_petrol"),saved("journey_gp"),saved("journey_pp"));
   int boot=BootStart.boot(this);
   if(boot>=0&&boot!=prefs.getInt("journey_boot",-1))journey.finish();
  }
  // Earlier gas averages included petrol-mode distance. That distance
  // cannot be separated retrospectively; start a clean LPG-only period.
  // Keep petrol totals, calibration, odometer, fills and journey cost.
  synchronized(BAR_LOCK){
   barGeneration=prefs.getLong("bar_reset_generation",0);
   if(prefs.getInt("bar_calc_version",0)==BarAverage.VERSION)
    bar.restore(prefs.getLong("bar_period_start",0),prefs.getLong("bar_block_count",0),saved("bar_volume"),saved("bar_distance"),saved("bar_partial_volume"),saved("bar_partial_distance"),saved("bar_partial_ms"));
   // Old petrol distance included LPG distance; discard only that average.
   // Existing LPG average, costs and calibration are unchanged.
   if(prefs.getInt("petrol_calc_version",0)==BarAverage.PETROL_VERSION)
    petrolBar.restore(prefs.getLong("petrol_period_start",0),prefs.getLong("petrol_block_count",0),saved("petrol_volume"),saved("petrol_distance"),saved("petrol_partial_volume"),saved("petrol_partial_distance"),saved("petrol_partial_ms"));
   totalsGeneration=prefs.getLong("fuel_totals_generation",0);
   totals.restore(saved("fuel_total_gas"),saved("fuel_total_petrol"));
  }
  latest=prefs.getString("stag_latest","");
  if(intent!=null&&intent.getBooleanExtra("boot",false))bootReadyAt=SystemClock.elapsedRealtime()+12000;
  long settle=ResumePolicy.settleUntil(SystemClock.elapsedRealtime(),prefs.getLong(BootStart.SETTLE,0));
  bootReadyAt=Math.max(bootReadyAt,settle);
  prefs.edit().remove("stag_at").remove("stag_rate").commit();
  paused=!interactive();
  IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);filter.addAction(Intent.ACTION_SCREEN_ON);
  registerReceiver(screen,filter,Context.RECEIVER_NOT_EXPORTED);receiverRegistered=true;
  Intent cancel=new Intent(this,StagMonitorService.class).setAction(STOP);
  PendingIntent pi=PendingIntent.getService(this,71,cancel,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  PendingIntent open=PendingIntent.getActivity(this,72,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("LPG • чтение STAG").setContentText("Фоновая телеметрия, только чтение").setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Стоп STAG",pi).build()).build();
  startForeground(71,n);active=true;stop=false;
  if(settle>0)retryStatus("Обновление • ожидаем освобождения STAG",bootReadyAt);
  else publish("Подключение STAG",false);
  worker=new Thread(this::supervise,"LPG-STAG");worker.start();return START_STICKY;
 }
 private static String load(InputStream in)throws IOException{try(InputStream i=in;ByteArrayOutputStream b=new ByteArrayOutputStream()){byte[] buf=new byte[4096];int n;while((n=i.read(buf))!=-1)b.write(buf,0,n);return b.toString("UTF-8");}}
 private void send(OutputStream out,String command)throws IOException{out.write((command+"\n").getBytes(StandardCharsets.US_ASCII));out.flush();}
 private byte[] response(int cmd,int len,long timeout)throws Exception{
  long end=SystemClock.elapsedRealtime()+timeout;
  while(SystemClock.elapsedRealtime()<end){guard();byte[] f=queue.poll(200,TimeUnit.MILLISECONDS);if(f==null)continue;if((f[4]&255)!=cmd||(len>0&&f.length!=len))throw new IOException("Неожиданный кадр STAG");return f;}
  throw new IOException("Нет ответа STAG");
 }
 private void publish(String state,boolean fresh){
  synchronized(BAR_LOCK){
  syncBarReset();syncFuelTotalsReset();
  FuelModel.Total t=model.total;
  if(!fresh){bar.breakContinuity();petrolBar.breakContinuity();journey.gap();totals.gap();}
  bar.expire(System.currentTimeMillis());petrolBar.expire(System.currentTimeMillis());
  SharedPreferences.Editor e=prefs.edit().putInt("gc_model",1).putString("stag_state",state).putLong("stag_retry_at",retryDeadline).putLong("stag_at",fresh?lastFrame:0).putLong("stag_rate",Double.doubleToLongBits(fresh?rate:Double.NaN)).putInt("stag_frames",t.frames)
   .putLong("stag_exposure",Double.doubleToLongBits(t.exposure)).putLong("stag_seconds",Double.doubleToLongBits(t.seconds)).putLong("stag_gaps",Double.doubleToLongBits(t.gapSeconds)).putLong("stag_gas_seconds",Double.doubleToLongBits(t.gasSeconds))
   .putLong("trip_exposure",Double.doubleToLongBits(trip.exposure)).putLong("trip_metres",Double.doubleToLongBits(trip.metres)).putLong("trip_seconds",Double.doubleToLongBits(trip.seconds)).putLong("trip_uncovered",Double.doubleToLongBits(trip.uncovered)).putString("stag_latest",latest)
   .putInt("bar_calc_version",BarAverage.VERSION).putLong("bar_period_start",bar.start).putLong("bar_block_count",bar.count).putLong("bar_volume",Double.doubleToLongBits(bar.litres)).putLong("bar_distance",Double.doubleToLongBits(bar.metres)).putLong("bar_partial_volume",Double.doubleToLongBits(bar.partLitres)).putLong("bar_partial_distance",Double.doubleToLongBits(bar.partMetres)).putLong("bar_partial_ms",Double.doubleToLongBits(bar.partMs)).putLong("bar_idle_at",fresh&&bar.hourly(lastFrame)?lastFrame:0);
  boolean trayChanged=prefs.getInt("bar_selected_fuel",10)!=trayFuel;
  e.putInt("bar_selected_fuel",trayFuel);
  if(fresh)e.putInt("last_fuel_mode",fuelMode).putInt("last_engine_rpm",engineRpm);
  e.putString("rate_source",fresh?rateSource:"").putLong("gas_display_rate",Double.doubleToLongBits(fresh?gasRate:Double.NaN))
   .putLong("petrol_live_lph",Double.doubleToLongBits(fresh?petrolRate:Double.NaN))
   .putInt("petrol_calc_version",BarAverage.PETROL_VERSION)
   .putLong("petrol_period_start",petrolBar.start).putLong("petrol_block_count",petrolBar.count)
   .putLong("petrol_volume",Double.doubleToLongBits(petrolBar.litres)).putLong("petrol_distance",Double.doubleToLongBits(petrolBar.metres))
   .putLong("petrol_partial_volume",Double.doubleToLongBits(petrolBar.partLitres)).putLong("petrol_partial_distance",Double.doubleToLongBits(petrolBar.partMetres))
   .putLong("petrol_partial_ms",Double.doubleToLongBits(petrolBar.partMs));
  e.putLong("fuel_total_gas",Double.doubleToLongBits(totals.gas))
   .putLong("fuel_total_petrol",Double.doubleToLongBits(totals.petrol));
  writeJourney(e);
  long now=SystemClock.elapsedRealtime();if(trayChanged||!fresh||now-lastDurableWrite>=2000){if(e.commit())lastDurableWrite=now;}else e.apply();
  }
 }
 private String retryMessage(){
  if(bridgeStatus.contains("LOCAL_GUARD_ERROR")||bridgeStatus.contains("LOCAL_WORKDIR_ERROR"))return "STAG • ошибка локального канала";
  if(bridgeStatus.contains("NO_GOC_SOCKET"))return "STAG • Bluetooth магнитолы недоступен";
  if(bridgeStatus.contains("NO_TARGET_CONFIRMATION"))return "STAG • адаптер Novacar недоступен";
  if(stopReason.contains("Нет ответа STAG"))return "STAG • адаптер не отвечает";
  return stopReason;
 }
 private void retryStatus(String reason,long deadline){
  retryDeadline=deadline;
  publish(reason,false);
 }
 private void logAttempt(){
  try(FileOutputStream log=openFileOutput(JOURNAL,MODE_APPEND)){
   log.write(("\nSTAG_CONNECT_ATTEMPT="+connectionAttempt+" elapsed_ms="+SystemClock.elapsedRealtime()+"\n").getBytes(StandardCharsets.UTF_8));
  }catch(IOException ignored){}
 }
 private void supervise(){
  int failures=0;long seenWake=wakeGeneration,clock=sleepClock(),retryAt=0;boolean blocked=false,wasAsleep=paused,probeUsed=false;
  try{
   while(!stop&&prefs.getBoolean("resume_requested",false)){
    boolean awake=interactive();
    long currentClock=sleepClock(),generation=wakeGeneration;
    if(generation!=seenWake||ResumePolicy.slept(clock,currentClock)||(wasAsleep&&awake)){
     failures=0;blocked=false;probeUsed=false;retryAt=0;retryDeadline=0;seenWake=generation;model.discontinuity();trip.discontinuity();
     if(awake){if(wasAsleep||ResumePolicy.slept(clock,currentClock))finishJourneyOnSleep();bootReadyAt=Math.max(bootReadyAt,SystemClock.elapsedRealtime()+ResumePolicy.WAKE_SETTLE_MS);retryStatus("Пробуждение • ожидаем готовность Bluetooth",bootReadyAt);}
    }
    clock=currentClock;wasAsleep=!awake;
    if(!ResumePolicy.shouldRun(!stop&&prefs.getBoolean("resume_requested",false),awake)){retryDeadline=0;publish("Сон магнитолы • чтение приостановлено",false);Thread.sleep(1000);continue;}
    if(SystemClock.elapsedRealtime()<bootReadyAt){Thread.sleep(500);continue;}
    if(finishing!=null||finishingData!=null||finishingStatus!=null){
     if(!finished()){Thread.sleep(500);continue;}
     finishing=null;finishingData=finishingStatus=null;
     localExitVerified=true;
     blocked=stopReason.contains("DIFFERENT_BLINK");
     retryAt=SystemClock.elapsedRealtime()+("TARGET_RELEASE_UNVERIFIED".equals(releaseState)?
       ResumePolicy.UNVERIFIED_RELEASE_COOLDOWN_MS:ResumePolicy.COOLDOWN_MS);
     if(!blocked)retryStatus("STAG • предыдущий сеанс завершён",retryAt);
    }
    if(reconnect){
     reconnect=false;
     if(!blocked&&!"TARGET_RELEASE_UNVERIFIED".equals(releaseState)){
      failures=0;retryAt=0;
     }
    }
    if(blocked){Thread.sleep(1000);continue;}
    if(SystemClock.elapsedRealtime()<retryAt){Thread.sleep(500);continue;}
    if(failures>=ResumePolicy.MAX_FAILURES)failures=0;
    ready=false;broken=false;bridgeStatus="";queue.clear();lastFrame=0;rate=Double.NaN;stopReason="";
    long before=sleepClock(),beforeWake=wakeGeneration;
    if(stop||!prefs.getBoolean("resume_requested",false))break;
    sessionGeneration=beforeWake;sessionRunning=true;
    retryDeadline=0;connectionAttempt++;
    if(prefs.contains(BootStart.SETTLE))prefs.edit().remove(BootStart.SETTLE).apply();
    publish("STAG • подключение • попытка №"+connectionAttempt,false);
    logAttempt();
    int framesBefore=model.total.frames;
    try{runReader();}finally{sessionRunning=false;releaseCleanupWake();}
    if(stop)break;
    model.discontinuity();trip.discontinuity();
    blocked=ResumePolicy.hardBlock(localExitVerified,releaseState,stopReason);
    if(model.total.frames>framesBefore){failures=0;probeUsed=false;}
    failures++;
    if(!interactive()||wakeGeneration!=beforeWake||ResumePolicy.slept(before,sleepClock())){wasAsleep=true;continue;}
    if(blocked&&ResumePolicy.mayRecheckLock(localExitVerified,releaseState,stopReason)){
     // Recheck the exclusive guard; never open a competing session.
     blocked=false;retryAt=SystemClock.elapsedRealtime()+ResumePolicy.COOLDOWN_MS;
     String local=bridgeStatus.contains("OLD_BRIDGE_STOPPING")?"завершаю старый процесс":
      bridgeStatus.contains("GUARD")?"локальная блокировка (flock)":
      bridgeStatus.contains("LIVE_PROCESS")?"ожидаю завершения старого процесса":"локальный сеанс ещё занят";
     retryStatus("STAG • "+local+" • №"+connectionAttempt,retryAt);
    }else if(blocked&&ResumePolicy.mayProbe(localExitVerified,releaseState,stopReason,probeUsed)){
     probeUsed=true;blocked=false;retryAt=SystemClock.elapsedRealtime()+ResumePolicy.UNVERIFIED_RELEASE_COOLDOWN_MS;
     retryStatus("STAG • связь потеряна, ожидаю адаптер Novacar • №"+connectionAttempt,retryAt);
    }else if(ResumePolicy.retry(failures,blocked)){
     retryAt=SystemClock.elapsedRealtime()+ResumePolicy.delay(failures);
     retryStatus(retryMessage()+" • №"+connectionAttempt,retryAt);
    }else if(!localExitVerified)publish("STAG • ожидаю завершения предыдущего соединения",false);
    else if(blocked)publish(stopReason+" • автоматический повтор заблокирован до безопасного восстановления",false);
    else {retryAt=SystemClock.elapsedRealtime()+ResumePolicy.COOLDOWN_MS;retryStatus(retryMessage()+" • №"+connectionAttempt,retryAt);}
   }
  }catch(InterruptedException ignored){Thread.currentThread().interrupt();}
  finally{
   retryDeadline=0;
   publish(releaseState.equals("TARGET_DISCONNECT_OBSERVED")?"STAG остановлен • отключение Novacar отмечено в журнале":releaseState.equals("TARGET_RELEASE_UNVERIFIED")?"STAG остановлен • отключение Novacar не подтверждено":"STAG остановлен • "+(releaseState.isEmpty()?"состояние Bluetooth неизвестно":releaseState),false);
   new Handler(Looper.getMainLooper()).post(()->{
    active=false;
    if(restartRequested&&prefs.getBoolean("resume_requested",false)){
     restartRequested=false;
     if(receiverRegistered){unregisterReceiver(screen);receiverRegistered=false;}
     onStartCommand(new Intent(this,StagMonitorService.class),0,0);
    }else{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
   });
  }
 }
 private void runReader(){
  OutputStream control=null;Thread data=null,err=null;boolean normal=false;FileOutputStream journal=null;localExitVerified=false;releaseState="";synchronized(releaseLog){releaseLog.setLength(0);}
  try{
   initialUsb=usb();if(initialUsb==null)throw new IOException("Нет контроля USB");
   String script=load(getAssets().open("stag-stream.sh"));
   guard();
   bridge=new ProcessBuilder("su","-c",script).start();final java.lang.Process proc=bridge;
   control=proc.getOutputStream();
   err=new Thread(()->{try(BufferedReader r=new BufferedReader(new InputStreamReader(proc.getErrorStream(),StandardCharsets.UTF_8))){String line;while((line=r.readLine())!=null){if("TARGET_READY".equals(line))ready=true;
    else if("TARGET_CONNECTING".equals(line)){bridgeStatus=line;publish("STAG • поиск адаптера Novacar • №"+connectionAttempt,false);}
    else if(line.startsWith("TARGET_DISCONNECT_OBSERVED")||line.startsWith("TARGET_RELEASE_UNVERIFIED")||line.startsWith("TARGET_CONNECTION_NOT_CONFIRMED")){releaseState=line;}
    else if(line.startsWith("RELEASE_EVENT")||line.startsWith("LOCAL_CLOSE_DONE")){synchronized(releaseLog){if(releaseLog.length()<12000)releaseLog.append(line).append('\n');}}
    else bridgeStatus=line;}}catch(IOException ignored){}},"STAG-status");err.start();
   data=new Thread(()->{try(InputStream in=new BufferedInputStream(proc.getInputStream())){StagFrames decoder=new StagFrames();int b;while((b=in.read())!=-1)decoder.feed(b,f->{if(!queue.offer(f))throw new IOException("Frame queue overflow");});}catch(IOException ignored){}finally{broken=true;}},"STAG-frames");data.start();
   long deadline=SystemClock.elapsedRealtime()+20000;
   while(!ready&&SystemClock.elapsedRealtime()<deadline){guard();Thread.sleep(100);}
   if(!ready)throw new IOException("Novacar BTU не подтверждён");
   guard();send(control,"INIT");response(0x80,44,8000);
   guard();send(control,"INFO");response(0x83,0,8000);
   journal=openFileOutput(JOURNAL,MODE_APPEND);long logBytes=getFileStreamPath(JOURNAL).length();
   long sessionClock=sleepClock();
   while(!stop){
    guard();if(ResumePolicy.slept(sessionClock,sleepClock()))throw new InterruptedIOException("Пробуждение магнитолы");send(control,"LIVE");byte[] bytes=response(0x94,109,8000);
    String hex=StagFrames.hex(bytes);Decoder.Sample s=Decoder.frame(hex);
    lastFrame=SystemClock.elapsedRealtime();double now=lastFrame/1000.0;rate=FuelModel.rate(s);fuelMode=PetrolModel.effectiveMode(s);engineRpm=s.rpm;gasRate=PetrolModel.gasRate(s);double mcd=McdStream.shared.petrol(s,lastFrame);
    petrolRate=Double.isFinite(mcd)?mcd:PetrolModel.referenceLph(s);
    rateSource=fuelMode==10?"Газ • STAG 0x67":fuelMode!=1?"Топливо не определено":s.rpm==0?"Двигатель выключен":Double.isFinite(mcd)?"Бензин • MCD":"Бензин • STAG";model.add(s,now);
    // Read speed, timestamp and distance from one atomic preferences snapshot.
    Map<String,?> snapshot=prefs.getAll();
    Object speedValue=snapshot.get("obd_speed"),atValue=snapshot.get("obd_at");
    double speed=Double.longBitsToDouble(speedValue instanceof Long?(Long)speedValue:Double.doubleToLongBits(Double.NaN));
    long speedAt=atValue instanceof Long?(Long)atValue:0L,age=lastFrame-speedAt;
    boolean obd=ObdMonitorService.active&&speedAt>0&&age>=0&&age<=3500&&Double.isFinite(speed)&&speed>=0&&speed<=180;
    Object distanceValue=snapshot.get("obd_m"),gapsValue=snapshot.get("obd_gaps"),sourceValue=snapshot.get("speed_source");
    double odometer=Double.longBitsToDouble(distanceValue instanceof Long?(Long)distanceValue:0L);
    long gaps=gapsValue instanceof Long?(Long)gapsValue:0L;
    int source=sourceValue instanceof Integer?(Integer)sourceValue:0;
    synchronized(BAR_LOCK){
     syncBarReset();syncFuelTotalsReset();
     long wall=System.currentTimeMillis();
     bar.acceptGas(wall,lastFrame,FuelModel.lph(FuelModel.DEFAULT_COEFFICIENT,gasRate),speed,obd,source,gaps,odometer,fuelMode);
     petrolBar.acceptPetrol(wall,lastFrame,petrolRate,speed,obd,source,gaps,odometer,fuelMode);
     if(!paused&&wakeGeneration==sessionGeneration){
      trayFuel=OverlayText.selectedFuel(trayFuel,OverlayText.indicatorMode(fuelMode,true,s.rpm),obd,speed);
      totals.accept(lastFrame,s.rpm,fuelMode,FuelModel.lph(FuelModel.DEFAULT_COEFFICIENT,gasRate),petrolRate);
      double coef=FuelModel.effectiveCoefficient(Double.longBitsToDouble(prefs.getLong("gc_coef",0)));
      double pk=PetrolModel.configuredMultiplier(Double.longBitsToDouble(prefs.getLong("petrol_factor",Double.doubleToLongBits(1))));
      journey.accept(lastFrame,s.rpm,fuelMode,FuelModel.lph(coef,gasRate),petrolRate*pk,KloPrices.gas(prefs),KloPrices.petrol(prefs));
     }
     KloPrices.refresh(prefs);
    }
    trip.add(now,gasRate,fuelMode,odometer,gaps,obd&&fuelMode==10);
    latest=(fuelMode==10?"ГАЗ":fuelMode==1?(s.mode==1?"БЕНЗИН":"БЕНЗИН (прогрев, по форсункам)"):"НЕИЗВЕСТНО")+" • "+s.rpm+" об/мин\nРежим STAG: "+s.mode+" → "+fuelMode+"\nPID 0x67: "+s.gcInstant+"\nГаз: "+Arrays.toString(s.gas)+"\nБензин: "+Arrays.toString(s.petrol);
    byte[] line=("LIVE_OK "+model.total.frames+" uptime="+String.format(Locale.ROOT,"%.3f",now)+"\nFRAME cmd=94 len=109 CHECKSUM_OK hex="+hex+"\nSOURCE "+rateSource+" petrol_ref_lph="+petrolRate+" gc="+s.gcInstant+"\n").getBytes(StandardCharsets.UTF_8);
    if(logBytes+line.length>3500000){journal.close();journal=openFileOutput(JOURNAL,MODE_PRIVATE);logBytes=0;}
    journal.write(line);logBytes+=line.length;publish("STAG подключён",true);
    long next=SystemClock.elapsedRealtime()+650;
    while(!stop&&SystemClock.elapsedRealtime()<next){guard();Thread.sleep(100);}
   }
   normal=true;
  }catch(Exception e){normal=stop;stopReason=stop?"Остановлено пользователем":("STAG остановлен: "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage()));}
  finally{
   publish("STAG • закрытие соединения",false);
   if(journal!=null)try{journal.close();}catch(IOException ignored){}
   if(control!=null){try{send(control,"STOP");}catch(IOException ignored){}try{control.close();}catch(IOException ignored){}}
   java.lang.Process p=bridge;
   boolean exited=p==null;
   if(p!=null){try{exited=p.waitFor(22000,TimeUnit.MILLISECONDS);if(!exited){p.destroy();exited=p.waitFor(2000,TimeUnit.MILLISECONDS);}}catch(Exception ignored){}}
   bridge=null;
   try{if(data!=null)data.join(1000);if(err!=null)err.join(1000);}catch(InterruptedException e){Thread.currentThread().interrupt();}
   localExitVerified=ResumePolicy.localClosed(exited,data!=null&&data.isAlive(),err!=null&&err.isAlive());
   if(!localExitVerified){finishing=p;finishingData=data;finishingStatus=err;}
   if(!localExitVerified)stopReason+=" • завершение процесса не подтверждено";
   if(!bridgeStatus.isEmpty())stopReason+=" • "+bridgeStatus;
   if(releaseState.equals("TARGET_RELEASE_UNVERIFIED"))stopReason+=" • Novacar: отключение не подтверждено";
   String releaseInfo=releaseState.isEmpty()?"TARGET_RELEASE_UNKNOWN":releaseState;
   // Keep the actual bridge failure in the journal even after earlier successful trips.
   try(FileOutputStream log=openFileOutput(JOURNAL,MODE_APPEND)){String events;synchronized(releaseLog){events=releaseLog.toString();}log.write(("\n=== STAG RELEASE ===\n"+events+"BRIDGE_STATUS="+bridgeStatus+"\nSTOP_REASON="+stopReason+"\n"+releaseInfo+"\nLOCAL_EXIT_VERIFIED="+localExitVerified+"\n").getBytes(StandardCharsets.UTF_8));}catch(IOException ignored){}
   prefs.edit().putString("release_state",releaseInfo).apply();
   publish(stopReason+" • "+releaseInfo,false);
   if(!localExitVerified)stopReason+=" • ожидаю завершения процесса STAG";
  }
 }
 @Override public void onDestroy(){if(sessionRunning)holdCleanupWake();stop=true;if(receiverRegistered){unregisterReceiver(screen);receiverRegistered=false;}if(!sessionRunning)releaseCleanupWake();super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}
