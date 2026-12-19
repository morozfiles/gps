package ua.stag.lpgmonitor;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.location.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.util.concurrent.TimeUnit;

public final class ObdMonitorService extends Service {
 private final SpeedMux tracker=new SpeedMux();
 private DirectObd direct;private String directAddress,directTransport;private final SpeedMux.FallbackGate gate=new SpeedMux.FallbackGate();private String lastDirectState="Ожидание Vgate";
 private HandlerThread thread;private Handler worker;private volatile boolean running;
 private LocationManager lm;private SpeedMux.Sample gps;
 private boolean asleep;private long sleepClock=-1,lastDurableWrite;private volatile boolean gpsAllowed;
 private void saveDistance(boolean fresh,SpeedMux.Sample chosen,String state){
  SharedPreferences.Editor e=getSharedPreferences("lpg",0).edit().putLong("obd_m",Double.doubleToLongBits(tracker.distance)).putLong("obd_gaps",tracker.gaps).putString("obd_state",state).putInt("speed_source",chosen==null?0:chosen.source).putLong("obd_speed",Double.doubleToLongBits(chosen==null?Double.NaN:chosen.speed)).putLong("obd_at",chosen==null?0:chosen.at);
  long now=SystemClock.elapsedRealtime();if(!fresh||now-lastDurableWrite>=2000){if(e.commit())lastDurableWrite=now;}else e.apply();
 }
 private boolean interactive(){PowerManager pm=getSystemService(PowerManager.class);return pm!=null&&pm.isInteractive();}
 private void restartGps(){if(lm==null)return;try{lm.removeUpdates(listener);lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,500L,0f,listener,thread.getLooper());}catch(Exception ignored){}}
 private static final Uri URI=Uri.parse("content://ua.obdgps.nav.fyt7870.lpg/obd");
 private static final String CHANNEL="lpg_obd",NAV_PACKAGE="ua.obdgps.nav.fyt7870";
 public static volatile boolean active;
 static volatile boolean diagnosticLease,diagnosticReleased;
 static synchronized boolean reserveDiagnostic(){if(diagnosticLease)return false;diagnosticReleased=false;diagnosticLease=true;return true;}
 static synchronized void releaseDiagnostic(){diagnosticLease=false;diagnosticReleased=false;}
 private volatile int navState=SpeedMux.UNKNOWN;
 private volatile long navChecked;private volatile boolean navCheckRunning;
 private volatile java.lang.Process navProbe;
 private final LocationListener listener=new LocationListener(){
  @Override public void onLocationChanged(Location l){
   double speed=l.getSpeed()*3.6;
   boolean good=l.hasSpeed()&&SpeedMux.speedOK(speed)&&(!l.hasSpeedAccuracy()||l.getSpeedAccuracyMetersPerSecond()<=5);
   // Keep the last real measurement through isolated unusable packets,
   // never refresh its timestamp artificially. Zero is a valid speed.
   long now=SystemClock.elapsedRealtime(),at=l.getElapsedRealtimeNanos()/1000000L;
   if(good){
    SpeedMux.Sample candidate=new SpeedMux.Sample(SpeedMux.GPS,"gps",speed,at);
    if(candidate.valid(now)&&(gps==null||at>=gps.at))gps=candidate;
   }
   // An impossible explicit velocity is not a valid position/speed sample.
   else if(l.hasSpeed()&&!SpeedMux.speedOK(speed))gps=null;
  }
  @Override public void onProviderDisabled(String provider){gps=null;}
  @Override public void onProviderEnabled(String provider){}
  @Override public void onStatusChanged(String provider,int status,Bundle extras){}
 };
 // Android 13 restricts other-app service inspection. The existing FYT root permission
 // allows a read-only activity-manager check, without starting the navigator's provider.
 // If the check fails, do not try to claim the OBD adapter.
 private void checkNav(long now){
  if(navCheckRunning||now-navChecked<800)return;
  navCheckRunning=true;
  new Thread(()->{
   int result=SpeedMux.UNKNOWN;
   java.lang.Process p=null;
   try{
    String cmd="dumpsys activity services "+NAV_PACKAGE+"; echo LPG_ACTIVITY_SPLIT; dumpsys activity activities";
    p=new ProcessBuilder("su","-c",cmd).redirectErrorStream(true).start();navProbe=p;
    final java.lang.Process proc=p;final ByteArrayOutputStream out=new ByteArrayOutputStream();
    Thread drain=new Thread(()->{try(InputStream in=proc.getInputStream()){byte[] buf=new byte[2048];int n;while((n=in.read(buf))!=-1){if(out.size()+n>2000000)break;out.write(buf,0,n);}}catch(IOException ignored){}},"LPG-nav-status-read");
    drain.start();
    if(p.waitFor(1800,TimeUnit.MILLISECONDS)&&p.exitValue()==0){
     drain.join(250);
     String s=out.toString("UTF-8");int split=s.indexOf("LPG_ACTIVITY_SPLIT");
     if(split>=0&&s.contains("ACTIVITY MANAGER SERVICES")&&s.contains("ACTIVITY MANAGER ACTIVITIES")){
      boolean found=false;
      for(String line:s.split("\\r?\\n")){
       if(line.contains(NAV_PACKAGE)&&(line.contains("ServiceRecord")&&line.contains("NavService")||line.contains("mResumedActivity")||line.contains("topResumedActivity")||line.contains("ResumedActivity"))){found=true;break;}
      }
      result=found?SpeedMux.ACTIVE:SpeedMux.INACTIVE;
     }
    }
   }catch(Exception ignored){}finally{
    if(p!=null&&p.isAlive())p.destroyForcibly();navProbe=null;
    navState=result;navChecked=SystemClock.elapsedRealtime();navCheckRunning=false;
    // Re-evaluate immediately when the asynchronous navigator-state probe completes.
    Handler h=worker;
    if(running&&h!=null){h.removeCallbacks(poll);h.post(poll);}
   }
  },"LPG-nav-status").start();
 }
 private long nextMcd;
 private void closeDirect(){if(direct!=null){
  boolean stream=direct.streaming();direct.close();direct=null;
  if(!stream)gate.attempted(SystemClock.elapsedRealtime());
 }}
 private final Runnable poll=new Runnable(){public void run(){
  if(!running)return;
  if(diagnosticLease){closeDirect();diagnosticReleased=true;}
  long now=SystemClock.elapsedRealtime();
  long clock=now-SystemClock.uptimeMillis();
  if(!interactive()){
   if(!asleep){closeDirect();gate.resetLoss();gps=null;tracker.accept(null,now);asleep=true;if(lm!=null)try{lm.removeUpdates(listener);}catch(Exception ignored){}}
   saveDistance(false,null,"Сон магнитолы");
   sleepClock=clock;worker.postDelayed(this,1000);return;
  }
  if(asleep||ResumePolicy.slept(sleepClock,clock)){asleep=false;gps=null;closeDirect();gate.resetLoss();tracker.accept(null,now);navState=SpeedMux.UNKNOWN;navChecked=0;restartGps();}
  sleepClock=clock;
  SpeedMux.Sample g=gps,n=null,d=null;
  boolean gpsGood=g!=null&&g.valid(now);
  // Check navigator even with a healthy GPS fix, not only during GPS outages.
  checkNav(now);
  int nav=now-navChecked<=2500&&navChecked>0?navState:SpeedMux.UNKNOWN;
  String state="Нет достоверной скорости";
  // Release our GATT before asking the running navigator for its first sample.
  // An unknown state is not permission to take the adapter.
  if(nav!=SpeedMux.INACTIVE)closeDirect();
  if(nav!=SpeedMux.INACTIVE){
   try(Cursor c=getContentResolver().query(URI,null,null,null,null)){
    if(c!=null&&c.moveToFirst()){
     long stamp=c.getLong(c.getColumnIndexOrThrow("sample_elapsed_ms"));
     if(c.getInt(c.getColumnIndexOrThrow("valid"))==1&&!c.isNull(c.getColumnIndexOrThrow("speed_kmh"))){
      SpeedMux.Sample candidate=new SpeedMux.Sample(SpeedMux.NAV,c.getString(c.getColumnIndexOrThrow("epoch")),c.getDouble(c.getColumnIndexOrThrow("speed_kmh")),stamp);
      if(candidate.valid(SystemClock.elapsedRealtime()))n=candidate;
     }
    }
   }catch(Exception ignored){}
  }
  now=SystemClock.elapsedRealtime();
  nav=now-navChecked<=2500&&navChecked>0?navState:SpeedMux.UNKNOWN;
  gpsGood=g!=null&&g.valid(now);
  if(nav==SpeedMux.INACTIVE)n=null;
  SharedPreferences config=getSharedPreferences("lpg",0);
  String address=config.getString("direct_mac",directAddress==null?"":directAddress);
  String transport=ObdTransport.normalize(config.getString("direct_transport","BLE"));
  if(!address.equals(directAddress)||!transport.equals(directTransport)){
   closeDirect();directAddress=address;directTransport=transport;nextMcd=0;
  }
  boolean wantMcd=gpsGood&&nav==SpeedMux.INACTIVE&&!diagnosticLease&&config.getBoolean("mcd_auto",true)&&!address.isEmpty();
  if(direct!=null&&direct.isClosed()&&gpsGood){lastDirectState=direct.state();direct=null;nextMcd=now+12000;}
  if(direct!=null&&(direct.streaming()!=wantMcd||nav!=SpeedMux.INACTIVE||diagnosticLease))closeDirect();
  boolean fallbackReady=gate.observe(now,g,n,nav);
  if(n!=null&&n.valid(now)){closeDirect();state="OBD нашего навигатора • приоритет";}
  else if(wantMcd){
   if(direct==null&&now>=nextMcd&&!diagnosticLease){
    direct=new DirectObd(ObdMonitorService.this,worker);
    direct.startStream(address,transport);
   }
   if(direct!=null)direct.gps(g);
   state="GPS • "+(direct==null?"Повтор MCD • "+lastDirectState:direct.state());
  }
  else if(gpsGood){closeDirect();state=diagnosticLease?"GPS • диагностика":(nav==SpeedMux.ACTIVE?"GPS • ожидаем скорость навигатора":"GPS / GNSS")+" • Vgate свободен";}
  else if(!SpeedMux.mayOpenObd(now,g,n,nav)){
   closeDirect();state=nav==SpeedMux.ACTIVE?"Навигатор работает • Vgate освобождён, ожидаем скорость":"Проверяем состояние навигатора • OBD не перехватываем";
  }else if(!fallbackReady){
   closeDirect();state="GPS/навигатор: проверяю потерю скорости • Vgate свободен ("+((gate.remaining(now)+999)/1000)+" с)";
  }else if(diagnosticLease){closeDirect();diagnosticReleased=true;state="Vgate • диагностика бензина";}
  else if(directAddress!=null&&!directAddress.isEmpty()){
   state=lastDirectState;
   if(direct!=null&&direct.isClosed()){state=lastDirectState=direct.state();direct=null;gate.attempted(now);}
   if(direct==null&&gate.canAttempt(now)){gate.attempted(now);direct=new DirectObd(ObdMonitorService.this,worker);direct.start(directAddress,directTransport);}
   if(direct==null)state=lastDirectState+" • пауза перед повтором Vgate";
   if(direct!=null){state=lastDirectState=direct.state();double v=direct.speed();if(SpeedMux.speedOK(v))d=new SpeedMux.Sample(SpeedMux.OBD,direct.epoch(),v,direct.sampleTime());}
  }else state="Нет GPS/навигатора • не выбран Vgate";
  now=SystemClock.elapsedRealtime();
  SpeedMux.Sample chosen=SpeedMux.choose(now,g,n,d,nav);
  tracker.accept(chosen,now);
  if(!running)return;
  saveDistance(true,chosen,state);
  worker.removeCallbacks(this);worker.postDelayed(this,350);
 }};
 @Override public void onCreate(){super.onCreate();getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"LPG • источники скорости",NotificationManager.IMPORTANCE_LOW));}
 @Override public int onStartCommand(Intent i,int flags,int id){
  if(i!=null&&"STOP".equals(i.getAction())){getSharedPreferences("lpg",0).edit().putBoolean("resume_speed",false).commit();stopSelf();return START_NOT_STICKY;}
  if(!getSharedPreferences("lpg",0).getBoolean("resume_requested",false)||!getSharedPreferences("lpg",0).getBoolean("resume_speed",false)){stopSelf();return START_NOT_STICKY;}
  if(running)return START_STICKY;
  android.content.SharedPreferences p=getSharedPreferences("lpg",0);
  directAddress=i==null?p.getString("direct_mac",""):i.getStringExtra("direct_address");
  if(directAddress==null)directAddress=p.getString("direct_mac","");
  directTransport=ObdTransport.normalize(p.getString("direct_transport","BLE"));
  Intent stop=new Intent(this,ObdMonitorService.class).setAction("STOP");
  PendingIntent pi=PendingIntent.getService(this,1,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  PendingIntent po=PendingIntent.getActivity(this,2,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("LPG • скорость и пробег").setContentText("Скорость и данные Vgate").setContentIntent(po).setOngoing(true).addAction(new Notification.Action.Builder(null,"Остановить",pi).build()).build();
  boolean permission=checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
  if(i!=null&&i.getBooleanExtra("boot",false))permission=permission&&checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED;
  p.edit().remove("obd_at").remove("obd_speed").putInt("speed_source",0).commit();
  startForeground(51,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC|(permission?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0));
  tracker.distance=Double.longBitsToDouble(p.getLong("obd_m",Double.doubleToLongBits(0)));
  tracker.gaps=p.getLong("obd_gaps",0);if(tracker.distance>0)tracker.gaps++;
  running=true;active=true;thread=new HandlerThread("LPG-speed");thread.start();worker=new Handler(thread.getLooper());
  if(permission)try{lm=getSystemService(LocationManager.class);if(lm!=null)lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,500L,0f,listener,thread.getLooper());}catch(Exception ignored){}
  worker.post(poll);return START_STICKY;
 }
 @Override public void onDestroy(){running=false;if(lm!=null)try{lm.removeUpdates(listener);}catch(Exception ignored){}if(navProbe!=null)navProbe.destroy();if(worker!=null){worker.removeCallbacksAndMessages(null);worker.post(()->{closeDirect();tracker.accept(null,SystemClock.elapsedRealtime());saveDistance(false,null,"Запись пробега остановлена");active=false;});}else active=false;if(thread!=null)thread.quitSafely();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}
