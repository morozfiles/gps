package ua.stag.lpgmonitor;

import android.content.*;
import android.provider.Settings;

/** Normal Android boot broadcast. Never launches an activity or changes permissions. */
public final class BootStart extends BroadcastReceiver {
 static final String KEY="boot_autostart";
 static int boot(Context c){return Settings.Global.getInt(c.getContentResolver(),Settings.Global.BOOT_COUNT,-1);}
 static void clearLive(SharedPreferences.Editor e){e.remove("stag_at").remove("stag_rate").remove("obd_at").remove("obd_speed").remove("bar_preview_until").remove("bar_idle_at").putInt("speed_source",0);}
 static void checkNewBoot(Context c,SharedPreferences p){
  int n=boot(c),old=p.getInt("last_boot_count",-1);
  if(n>=0&&n!=old){
   SharedPreferences.Editor e=p.edit().putInt("last_boot_count",n);
   clearLive(e);
   if(!p.getBoolean(KEY,false))e.putBoolean("resume_requested",false).putBoolean("resume_speed",false);
   e.commit();
  }
 }
 // Called on the main thread, including when the launcher wins the race with
 // MY_PACKAGE_REPLACED. Use the installation stamp, not wall time on this HU.
 static final String SETTLE="stag_update_deadline";
 static void prepareUpdate(Context c,SharedPreferences p,boolean broadcast){
  long installed;
  try{installed=c.getPackageManager().getPackageInfo(c.getPackageName(),0).lastUpdateTime;}
  catch(Exception ex){installed=0;}
  long previous=p.getLong("stag_install_stamp",-1);
  if(previous==installed&&(!broadcast||installed!=0))return;
  int n=boot(c),old=p.getInt("last_boot_count",-1);
  boolean wanted=ResumePolicy.resumeAfterUpdate(p.getBoolean("resume_requested",false),old,n,p.getBoolean(KEY,false));
  SharedPreferences.Editor e=p.edit().putLong("stag_install_stamp",installed);
  if(!StagMonitorService.active){
   clearLive(e);
   long until=wanted?android.os.SystemClock.elapsedRealtime()+ResumePolicy.UPDATE_SETTLE_MS:0;
   e.putLong(SETTLE,until).putLong("stag_retry_at",until).remove("rate_source")
    .putString("stag_state",wanted?"Обновление • ожидаем освобождения STAG":"STAG выключен");
   if(!wanted)e.putBoolean("resume_requested",false).putBoolean("resume_speed",false);
  }
  e.commit();
 }
 static void restore(Context c,SharedPreferences p,boolean background){
  if(!p.getBoolean("resume_requested",false))return;
  if(!StagMonitorService.active)try{
   c.startForegroundService(new Intent(c,StagMonitorService.class).putExtra("restore",true));
  }catch(RuntimeException ex){p.edit().putString("stag_state","Открой расходомер для подключения STAG • "+ex.getClass().getSimpleName()).apply();}
  if(p.getBoolean("resume_speed",false)&&!ObdMonitorService.active)try{
   c.startForegroundService(new Intent(c,ObdMonitorService.class).putExtra("boot",background));
  }catch(RuntimeException ex){p.edit().putString("obd_state","Восстановление скорости • "+ex.getClass().getSimpleName()).apply();}
 }
 @Override public void onReceive(Context c,Intent i){
  if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())){
   SharedPreferences settings=c.getSharedPreferences("lpg",0);
   prepareUpdate(c,settings,true);
   restore(c,settings,true);
   ClockGuardService.ensure(c);return;
  }
  if(!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()))return;
  ClockGuardService.ensure(c);
  SharedPreferences p=c.getSharedPreferences("lpg",0);
  boolean enabled=p.getBoolean(KEY,false);
  SharedPreferences.Editor e=p.edit().putInt("last_boot_count",boot(c)).putBoolean("resume_requested",enabled).putBoolean("resume_speed",enabled).putString("stag_state",enabled?"Автозапуск STAG • ожидание магнитолы":"STAG выключен").putString("obd_state",enabled?"Автозапуск источников скорости":"OBD выключен");
  clearLive(e);e.remove(SETTLE).commit();
  if(!enabled)return;
  try{c.startForegroundService(new Intent(c,StagMonitorService.class).putExtra("boot",true));}
  catch(RuntimeException ex){p.edit().putString("stag_state","Автозапуск STAG: "+ex.getClass().getSimpleName()).commit();}
  try{c.startForegroundService(new Intent(c,ObdMonitorService.class).putExtra("boot",true));}
  catch(RuntimeException ex){p.edit().putString("obd_state","Автозапуск скорости: "+ex.getClass().getSimpleName()).commit();}
 }
}
