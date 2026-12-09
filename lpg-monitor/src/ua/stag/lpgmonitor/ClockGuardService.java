package ua.stag.lpgmonitor;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import java.io.File;
import java.util.TimeZone;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Owner-controlled system clock synchronization. Independent of STAG and GNSS. */
public final class ClockGuardService extends Service {
 static final String KEY="clock_guard_enabled", STATUS="clock_guard_status";
 private static final String CHANNEL="lpg_clock",OFF="CLOCK_GUARD_OFF";
 private SharedPreferences prefs;
 private HandlerThread thread;
 private Handler worker;
 private volatile boolean running;
 private boolean registered;
 private long anchorAt=-1,anchorEpoch=-1,lastSaved=-1;
 private int anchorBoot=-1;
 private volatile boolean active;
 private final BroadcastReceiver events=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){kick();}};
 static boolean enabled(SharedPreferences p){return p.getBoolean(KEY,true);}
 static void ensure(Context c){
  SharedPreferences p=c.getSharedPreferences("lpg",0);
  if(!enabled(p)&&!p.getBoolean("clock_guard_saved",false))return;
  try{c.startForegroundService(new Intent(c,ClockGuardService.class));}
  catch(RuntimeException ex){p.edit().putString(STATUS,"Не удалось запустить защиту: "+ex.getClass().getSimpleName()).apply();}
 }
 @Override public void onCreate(){
  super.onCreate();prefs=getSharedPreferences("lpg",0);
  NotificationManager nm=getSystemService(NotificationManager.class);
  nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Защита времени Украины",NotificationManager.IMPORTANCE_LOW));
  thread=new HandlerThread("LPG-clock");thread.start();worker=new Handler(thread.getLooper());
  anchorBoot=prefs.getInt("clock_anchor_boot",-1);anchorAt=prefs.getLong("clock_anchor_at",-1);anchorEpoch=prefs.getLong("clock_anchor_epoch",-1);
  IntentFilter filter=new IntentFilter();filter.addAction(Intent.ACTION_TIME_CHANGED);filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);filter.addAction(Intent.ACTION_SCREEN_ON);
  registerReceiver(events,filter,Context.RECEIVER_NOT_EXPORTED);registered=true;running=true;
 }
 @Override public int onStartCommand(Intent i,int flags,int id){
  if(i!=null&&OFF.equals(i.getAction()))prefs.edit().putBoolean(KEY,false).commit();
  PendingIntent open=PendingIntent.getActivity(this,91,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
  PendingIntent off=PendingIntent.getService(this,92,new Intent(this,ClockGuardService.class).setAction(OFF),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
  Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_recent_history).setContentTitle("LPG • Защита времени Украины").setContentText("Сетевые часы • без GPS").setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Выключить",off).build()).build();
  startForeground(91,n);active=true;kick();return START_STICKY;
 }
 private void kick(){Handler h=worker;if(running&&h!=null){h.removeCallbacks(tick);h.post(tick);}}
 private final Runnable tick=new Runnable(){public void run(){
  if(!running)return;
  try{
   if(!enabled(prefs)){
    if(restore()){status("Выключено • прежние настройки времени восстановлены");new Handler(Looper.getMainLooper()).post(()->{if(!enabled(prefs)){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}else kick();});return;}
    status("Выключено • не удалось восстановить настройки, повтор");
   }else protect();
  }catch(Exception e){status("Защита времени: "+e.getClass().getSimpleName());}
  if(running){worker.removeCallbacks(this);worker.postDelayed(this,ClockPolicy.CHECK_MS);}
 }};
 private void status(String s){if(!s.equals(prefs.getString(STATUS,"")))prefs.edit().putString(STATUS,s).apply();}
 private int automatic(String key){return Settings.Global.getInt(getContentResolver(),key,1)==0?0:1;}
 private static String localZone(){return TimeZone.getDefault().getID();}
 private static String kyiv(){return Arrays.asList(TimeZone.getAvailableIDs()).contains("Europe/Kyiv")?"Europe/Kyiv":"Europe/Kiev";}
 private boolean root(String command){
  java.lang.Process p=null;
  try{
   // Only fixed time-setting operations or validated numeric/time-zone values
   // are passed to the device owner's existing root manager.
   p=new ProcessBuilder("su","-c",command).redirectErrorStream(true).redirectOutput(new File("/dev/null")).start();
   return p.waitFor(5,TimeUnit.SECONDS)&&p.exitValue()==0;
  }catch(Exception e){return false;}
  finally{if(p!=null&&p.isAlive())p.destroyForcibly();}
 }
 private boolean setAutomatic(String key,int value){return automatic(key)==value||root("settings put global "+key+" "+value);}
 private boolean setZone(String zone){return ClockPolicy.safeZone(zone)&&(localZone().equals(zone)||root("cmd alarm set-timezone "+zone));}
 private boolean restore(){
  if(!prefs.getBoolean("clock_guard_saved",false))return true;
  String zone=prefs.getString("clock_previous_zone","");
  boolean ok=true;
  if(ClockPolicy.safeZone(zone))ok=setZone(zone);
  ok=setAutomatic("auto_time_zone",prefs.getInt("clock_previous_auto_zone",1))&&ok;
  ok=setAutomatic("auto_time",prefs.getInt("clock_previous_auto",1))&&ok;
  if(ok)prefs.edit().remove("clock_guard_saved").remove("clock_previous_zone").remove("clock_previous_auto").remove("clock_previous_auto_zone").commit();
  return ok;
 }
 private void protect(){
  if(!prefs.getBoolean("clock_guard_saved",false)){
   if(!prefs.edit().putBoolean("clock_guard_saved",true).putInt("clock_previous_auto",automatic("auto_time")).putInt("clock_previous_auto_zone",automatic("auto_time_zone")).putString("clock_previous_zone",localZone()).commit()){status("Не удалось сохранить настройки времени");return;}
  }
  if(!enabled(prefs))return;
  boolean ok=setAutomatic("auto_time",0);
  if(!enabled(prefs))return;
  ok=setAutomatic("auto_time_zone",0)&&ok;
  if(!enabled(prefs))return;
  if(!ClockPolicy.ukraineZone(localZone()))ok=setZone(kyiv())&&ok;
  if(!enabled(prefs))return;
  if(!ok||automatic("auto_time")!=0||automatic("auto_time_zone")!=0){status("Нет доступа к системным настройкам • проверьте root");return;}
  int boot=BootStart.boot(this);long now=SystemClock.elapsedRealtime(),trusted=-1;
  boolean network=false;
  try{
   long v=SystemClock.currentNetworkTimeClock().millis();long at=SystemClock.elapsedRealtime();
   if(ClockPolicy.plausible(v)){
    trusted=v;now=at;network=true;anchorEpoch=v;anchorAt=at;anchorBoot=boot;
    if(boot>=0&&(lastSaved<0||at-lastSaved>=300000)){prefs.edit().putInt("clock_anchor_boot",boot).putLong("clock_anchor_at",at).putLong("clock_anchor_epoch",v).commit();lastSaved=at;}
   }
  }catch(RuntimeException ignored){}
  if(!network)trusted=ClockPolicy.estimate(boot,anchorBoot,now,anchorAt,anchorEpoch);
  if(!ClockPolicy.plausible(trusted)){status("Часовой пояс Украина • ожидаем сетевое время");return;}
  long target=trusted+Math.max(0,SystemClock.elapsedRealtime()-now);
  if(!enabled(prefs))return;
  if(ClockPolicy.needsCorrection(System.currentTimeMillis(),target)){
   if(!root("cmd alarm set-time "+target)){status("Не удалось установить системное время • проверьте root");return;}
  }
  long expected=trusted+Math.max(0,SystemClock.elapsedRealtime()-now);
  if(ClockPolicy.needsCorrection(System.currentTimeMillis(),expected)||!ClockPolicy.ukraineZone(localZone())){
   status("Прошивка меняет время • повтор проверки");return;
  }
  status(network?"Активна • время из сети, Украина":"Активна • отсчёт от последней сетевой синхронизации");
 }
 @Override public void onDestroy(){running=false;active=false;if(registered){unregisterReceiver(events);registered=false;}if(worker!=null)worker.removeCallbacksAndMessages(null);if(thread!=null)thread.quitSafely();super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}
