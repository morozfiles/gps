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
 @Override public void onReceive(Context c,Intent i){
  if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())){ClockGuardService.ensure(c);return;}
  if(!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()))return;
  ClockGuardService.ensure(c);
  SharedPreferences p=c.getSharedPreferences("lpg",0);
  boolean enabled=p.getBoolean(KEY,false);
  SharedPreferences.Editor e=p.edit().putInt("last_boot_count",boot(c)).putBoolean("resume_requested",enabled).putBoolean("resume_speed",enabled).putString("stag_state",enabled?"Автозапуск STAG • ожидание магнитолы":"STAG выключен").putString("obd_state",enabled?"Автозапуск источников скорости":"OBD выключен");
  clearLive(e);e.commit();
  if(!enabled)return;
  try{c.startForegroundService(new Intent(c,StagMonitorService.class).putExtra("boot",true));}
  catch(RuntimeException ex){p.edit().putString("stag_state","Автозапуск STAG: "+ex.getClass().getSimpleName()).commit();}
  try{c.startForegroundService(new Intent(c,ObdMonitorService.class).putExtra("boot",true));}
  catch(RuntimeException ex){p.edit().putString("obd_state","Автозапуск скорости: "+ex.getClass().getSimpleName()).commit();}
 }
}
