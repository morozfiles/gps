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
 private volatile boolean stop,ready,broken;
 private volatile String bridgeStatus="";
 private volatile java.lang.Process bridge;
 private Thread worker;
 private final ArrayBlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(16);
 private final FuelModel.Accumulator model=new FuelModel.Accumulator();
 private final TripFuel trip=new TripFuel();
 private android.content.SharedPreferences prefs;
 private Set<String> initialUsb;
 private long lastFrame;
 private String latest="";
 private double rate=Double.NaN;
 private String stopReason="Остановлено пользователем";
 private Set<String> usb(){try{UsbManager m=getSystemService(UsbManager.class);if(m==null)return null;Set<String> a=new HashSet<>();for(UsbDevice d:m.getDeviceList().values())a.add(d.getDeviceName()+":"+d.getVendorId()+":"+d.getProductId());return a;}catch(Exception e){return null;}}
 private void guard()throws IOException{
  if(stop)throw new InterruptedIOException("STOP");
  Set<String> current=usb();
  if(initialUsb==null||current==null||!current.containsAll(initialUsb))throw new IOException("USB изменился — STAG остановлен");
  if(broken)throw new IOException("Поток STAG закрыт");
 }
 @Override public void onCreate(){super.onCreate();prefs=getSharedPreferences("lpg",0);getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Фоновое чтение STAG",NotificationManager.IMPORTANCE_LOW));}
 @Override public int onStartCommand(Intent intent,int flags,int id){
  if(intent!=null&&STOP.equals(intent.getAction())){stop=true;return START_NOT_STICKY;}
  if(active)return START_NOT_STICKY;
  Intent cancel=new Intent(this,StagMonitorService.class).setAction(STOP);
  PendingIntent pi=PendingIntent.getService(this,71,cancel,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  PendingIntent open=PendingIntent.getActivity(this,72,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("LPG • чтение STAG").setContentText("Фоновая телеметрия, только чтение").setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Стоп STAG",pi).build()).build();
  startForeground(71,n);active=true;stop=false;
  publish("Подключение STAG",false);
  worker=new Thread(this::runReader,"LPG-STAG");worker.start();return START_NOT_STICKY;
 }
 private static String load(InputStream in)throws IOException{try(InputStream i=in;ByteArrayOutputStream b=new ByteArrayOutputStream()){byte[] buf=new byte[4096];int n;while((n=i.read(buf))!=-1)b.write(buf,0,n);return b.toString("UTF-8");}}
 private void send(OutputStream out,String command)throws IOException{out.write((command+"\n").getBytes(StandardCharsets.US_ASCII));out.flush();}
 private byte[] response(int cmd,int len,long timeout)throws Exception{
  long end=SystemClock.elapsedRealtime()+timeout;
  while(SystemClock.elapsedRealtime()<end){guard();byte[] f=queue.poll(200,TimeUnit.MILLISECONDS);if(f==null)continue;if((f[4]&255)!=cmd||(len>0&&f.length!=len))throw new IOException("Неожиданный кадр STAG");return f;}
  throw new IOException("Нет ответа STAG");
 }
 private void publish(String state,boolean fresh){
  FuelModel.Total t=model.total;
  prefs.edit().putInt("gc_model",1).putString("stag_state",state).putLong("stag_at",fresh?lastFrame:0).putLong("stag_rate",Double.doubleToLongBits(fresh?rate:Double.NaN)).putInt("stag_frames",t.frames)
   .putLong("stag_exposure",Double.doubleToLongBits(t.exposure)).putLong("stag_seconds",Double.doubleToLongBits(t.seconds)).putLong("stag_gaps",Double.doubleToLongBits(t.gapSeconds)).putLong("stag_gas_seconds",Double.doubleToLongBits(t.gasSeconds))
   .putLong("trip_exposure",Double.doubleToLongBits(trip.exposure)).putLong("trip_metres",Double.doubleToLongBits(trip.metres)).putLong("trip_seconds",Double.doubleToLongBits(trip.seconds)).putLong("trip_uncovered",Double.doubleToLongBits(trip.uncovered)).putString("stag_latest",latest).apply();
 }
 private void runReader(){
  OutputStream control=null;Thread data=null,err=null;boolean normal=false;FileOutputStream journal=null;
  try{
   initialUsb=usb();if(initialUsb==null)throw new IOException("Нет контроля USB");
   String script=load(getAssets().open("stag-stream.sh"));
   if(stop)throw new InterruptedIOException("STOP");
   bridge=new ProcessBuilder("su","-c",script).start();final java.lang.Process proc=bridge;
   control=proc.getOutputStream();
   err=new Thread(()->{try(BufferedReader r=new BufferedReader(new InputStreamReader(proc.getErrorStream(),StandardCharsets.UTF_8))){String line;while((line=r.readLine())!=null){if("TARGET_READY".equals(line))ready=true;else bridgeStatus=line;}}catch(IOException ignored){}},"STAG-status");err.start();
   data=new Thread(()->{try(InputStream in=new BufferedInputStream(proc.getInputStream())){StagFrames decoder=new StagFrames();int b;while((b=in.read())!=-1)decoder.feed(b,f->{if(!queue.offer(f))throw new IOException("Frame queue overflow");});}catch(IOException ignored){}finally{broken=true;}},"STAG-frames");data.start();
   long deadline=SystemClock.elapsedRealtime()+20000;
   while(!ready&&SystemClock.elapsedRealtime()<deadline){guard();Thread.sleep(100);}
   if(!ready)throw new IOException("Novacar BTU не подтверждён");
   guard();send(control,"INIT");response(0x80,44,5000);
   send(control,"INFO");response(0x83,0,5000);
   journal=openFileOutput(JOURNAL,MODE_PRIVATE);long logBytes=0;
   while(!stop){
    guard();send(control,"LIVE");byte[] bytes=response(0x94,109,5000);
    String hex=StagFrames.hex(bytes);Decoder.Sample s=Decoder.frame(hex);
    lastFrame=SystemClock.elapsedRealtime();double now=lastFrame/1000.0;rate=FuelModel.rate(s);model.add(s,now);
    double speed=Double.longBitsToDouble(prefs.getLong("obd_speed",Double.doubleToLongBits(Double.NaN)));
    long age=lastFrame-prefs.getLong("obd_at",0);
    boolean obd=ObdMonitorService.active&&age>=0&&age<=3500&&Double.isFinite(speed)&&speed>=0&&speed<=180;
    trip.add(now,rate,s.mode,Double.longBitsToDouble(prefs.getLong("obd_m",0)),prefs.getLong("obd_gaps",0),obd);
    latest=(s.mode==10?"ГАЗ":s.mode==1?"БЕНЗИН":"НЕИЗВЕСТНО")+" • "+s.rpm+" об/мин\nPID 0x67: "+s.gcInstant+"\nГаз: "+Arrays.toString(s.gas)+"\nБензин: "+Arrays.toString(s.petrol);
    byte[] line=("LIVE_OK "+model.total.frames+" uptime="+String.format(Locale.ROOT,"%.3f",now)+"\nFRAME cmd=94 len=109 CHECKSUM_OK hex="+hex+"\n").getBytes(StandardCharsets.UTF_8);
    if(logBytes+line.length>3500000){journal.close();journal=openFileOutput(JOURNAL,MODE_PRIVATE);logBytes=0;}
    journal.write(line);logBytes+=line.length;publish("STAG подключён",true);
    long next=SystemClock.elapsedRealtime()+650;
    while(!stop&&SystemClock.elapsedRealtime()<next){guard();Thread.sleep(100);}
   }
   normal=true;
  }catch(Exception e){normal=stop;stopReason=stop?"Остановлено пользователем":("STAG остановлен: "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage()));}
  finally{
   if(journal!=null)try{journal.close();}catch(IOException ignored){}
   if(control!=null){if(normal&&ready)try{send(control,"STOP");}catch(IOException ignored){}try{control.close();}catch(IOException ignored){}}
   java.lang.Process p=bridge;
   boolean exited=p==null;
   if(p!=null){try{exited=p.waitFor(4000,TimeUnit.MILLISECONDS);if(!exited){p.destroy();exited=p.waitFor(2000,TimeUnit.MILLISECONDS);}}catch(Exception ignored){}}
   bridge=null;
   if(!exited)stopReason+=" • завершение процесса не подтверждено";
   else if(!bridgeStatus.isEmpty()&&model.total.frames==0)stopReason+=" • "+bridgeStatus;
   publish(stopReason+" • освобождение BT не подтверждено",false);
   active=false;new Handler(Looper.getMainLooper()).post(()->{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();});
  }
 }
 @Override public void onDestroy(){stop=true;super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}
