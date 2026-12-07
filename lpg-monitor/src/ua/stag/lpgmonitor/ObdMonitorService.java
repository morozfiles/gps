package ua.stag.lpgmonitor;
import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
public final class ObdMonitorService extends Service {
 private final ObdDistance tracker=new ObdDistance();
 private DirectObd direct;
 private String directAddress;
 private HandlerThread thread;private Handler worker;private volatile boolean running;
 private static final Uri URI=Uri.parse("content://ua.obdgps.nav.fyt7870.lpg/obd");
 private static final String CHANNEL="lpg_obd";
 public static volatile boolean active;
 private final Runnable poll=new Runnable(){public void run(){
  if(!running)return;
  String state="Навигатор недоступен • OBD не занят расходомером";double speed=Double.NaN;boolean navValid=false;
  try(Cursor c=getContentResolver().query(URI,null,null,null,null)){
   if(c!=null&&c.moveToFirst()){
    long stamp=c.getLong(c.getColumnIndexOrThrow("sample_elapsed_ms"));
    long age=SystemClock.elapsedRealtime()-stamp;
    boolean valid=c.getInt(c.getColumnIndexOrThrow("valid"))==1&&age>=0&&age<=3500;
    if(valid)speed=c.getDouble(c.getColumnIndexOrThrow("speed_kmh"));
    valid=valid&&Double.isFinite(speed)&&speed>=0&&speed<=250;
    if(valid){navValid=true;if(direct!=null){direct.close();direct=null;}directAddress=null;tracker.accept(c.getString(c.getColumnIndexOrThrow("epoch")),true,c.getDouble(c.getColumnIndexOrThrow("distance_m")),c.getLong(c.getColumnIndexOrThrow("discontinuities")));
     state="OBD навигатора • данные актуальны";
    }else {state="OBD навигатора • нет свежей скорости";speed=Double.NaN;}
   }
  }catch(Exception e){}
  if(!navValid){
   if(direct==null&&directAddress!=null){direct=new DirectObd(ObdMonitorService.this,worker);direct.start(directAddress);directAddress=null;}
   if(direct!=null){speed=direct.speed();state=direct.state();if(Double.isFinite(speed))tracker.accept(direct.epoch(),true,direct.metres(),direct.gaps());else tracker.lost();}else tracker.lost();
  }
  if(!running)return;
  getSharedPreferences("lpg",0).edit().putLong("obd_m",Double.doubleToLongBits(tracker.distance)).putLong("obd_gaps",tracker.gaps).putString("obd_state",state).putLong("obd_speed",Double.doubleToLongBits(speed)).putLong("obd_at",SystemClock.elapsedRealtime()).apply();
  worker.postDelayed(this,1000);
 }};
 @Override public void onCreate(){super.onCreate();NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Пробег LPG (OBD навигатора)",NotificationManager.IMPORTANCE_LOW));}
 @Override public int onStartCommand(Intent i,int flags,int id){
  if(i!=null&&"STOP".equals(i.getAction())){stopSelf();return START_NOT_STICKY;}
  if(running)return START_NOT_STICKY;
  directAddress=i==null?null:i.getStringExtra("direct_address");
  Intent stop=new Intent(this,ObdMonitorService.class).setAction("STOP");
  PendingIntent pi=PendingIntent.getService(this,1,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  Intent open=new Intent(this,MainActivity.class);
  PendingIntent po=PendingIntent.getActivity(this,2,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("LPG • пробег от навигатора").setContentText("OBD навигатора или выбранный Vgate BLE").setContentIntent(po).setOngoing(true).addAction(new Notification.Action.Builder(null,"Остановить",pi).build()).build();
  startForeground(51,n);
  android.content.SharedPreferences p=getSharedPreferences("lpg",0);
  tracker.distance=Double.longBitsToDouble(p.getLong("obd_m",Double.doubleToLongBits(0)));
  tracker.gaps=p.getLong("obd_gaps",0);if(tracker.distance>0)tracker.gaps++;
  running=true;active=true;thread=new HandlerThread("LPG-OBD");thread.start();worker=new Handler(thread.getLooper());worker.post(poll);return START_NOT_STICKY;
 }
 @Override public void onDestroy(){running=false;active=false;if(worker!=null){worker.removeCallbacksAndMessages(null);worker.post(()->{if(direct!=null){direct.close();direct=null;}});}if(thread!=null)thread.quitSafely();getSharedPreferences("lpg",0).edit().putString("obd_state","Запись пробега остановлена").remove("obd_at").apply();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}