package ua.stag.lpgmonitor;
import android.bluetooth.*;
import android.content.Context;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.*;
import java.util.regex.*;
import java.nio.charset.StandardCharsets;
@SuppressWarnings("MissingPermission")
final class DirectObd {
 private static final UUID SERVICE=UUID.fromString("000018f0-0000-1000-8000-00805f9b34fb"), TX=UUID.fromString("00002af1-0000-1000-8000-00805f9b34fb"), RX=UUID.fromString("00002af0-0000-1000-8000-00805f9b34fb"), CCC=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
 private FuelDiagnosticPlan diagnostic;
 private long streamId,streamAt;
 private SpeedMux.Sample gpsReference;
 private String lastGood;
 boolean streaming(){return streamId!=0;}
 void gps(SpeedMux.Sample sample){gpsReference=sample;}
 void startStream(String mac,String selectedTransport){
  streamId=McdStream.shared.open();
  startDiagnostic(mac,selectedTransport,new FuelDiagnosticPlan(FuelDiagnosticPlan.MCD));
  h.postDelayed(()->{if(!closed&&streaming()&&streamAt==0)fail("Нет потока MCD");},115000);
 }
 private void streamLines(){
  int start=0;
  for(int i=0;i<buffer.length();i++){
   char ch=buffer.charAt(i);
   if(ch!='\r'&&ch!='\n'&&ch!='>')continue;
   String line=buffer.substring(start,i).trim();start=i+1;
   long now=SystemClock.elapsedRealtime();
   if(!line.isEmpty()&&McdStream.shared.frame(streamId,line,now,gpsReference)){
    lastGood=line;streamAt=now;
   }
   if(ch=='>'){processReply(lastGood==null?"NO DATA":lastGood);return;}
  }
  if(start>0)buffer.delete(0,start);
 }
 private void releaseStream(){
  if(!streaming())return;
  McdStream.shared.close(streamId);streamId=0;
  if(!closed&&"ATMA".equals(pending)){
   // Interrupt ELM monitor before releasing Bluetooth to another owner.
   try{
    if(sppOut!=null){sppOut.write(13);sppOut.flush();}
    else if(gatt!=null&&tx!=null)gatt.writeCharacteristic(tx,new byte[]{13},
     (tx.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE)!=0?BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT:BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
   }catch(Exception ignored){}
   pending=null;
  }
 }
 private ElmSpeedProtocol protocol;private String protocolKey;private long lastSent;
 private final Context ctx;private final Handler h;private BluetoothGatt gatt;private BluetoothGattCharacteristic tx,rx;
 private BluetoothSocket spp;private OutputStream sppOut;private ExecutorService sppWriter;private Thread sppReader;private String transport=ObdTransport.BLE;
 private boolean closed=true;private boolean receivedSpeed;private String pending;private long requestId;private final StringBuilder buffer=new StringBuilder();
 private double speed=Double.NaN,metres;private long stamp,gaps;private String state="OBD не подключён";private final String epoch=UUID.randomUUID().toString();
 DirectObd(Context c,Handler handler){ctx=c;h=handler;}
 boolean isClosed(){return closed;} long sampleTime(){return stamp;}
 String epoch(){return epoch;} double metres(){return metres;} long gaps(){return gaps;}
 double speed(){return !closed&&stamp>0&&SystemClock.elapsedRealtime()-stamp<=3500?speed:Double.NaN;}
 String state(){if(streaming()&&"ATMA".equals(pending))return streamAt>0&&SystemClock.elapsedRealtime()-streamAt<=1250?"MCD подключён":"Ожидание MCD";return diagnostic!=null&&diagnostic.mcd()&&"ATMA".equals(pending)?diagnostic.prompt(SystemClock.elapsedRealtime()):state;}
 boolean startDiagnostic(String mac,String selectedTransport,FuelDiagnosticPlan plan){diagnostic=plan;return start(mac,selectedTransport);}
 boolean start(String mac,String selectedTransport){
  try{
   protocolKey="elm_working_"+ObdTransport.key(mac,selectedTransport);
   protocol=new ElmSpeedProtocol(ctx.getSharedPreferences("lpg",0).getString(protocolKey,""));
   BluetoothManager m=ctx.getSystemService(BluetoothManager.class);
   if(m==null||m.getAdapter()==null||!m.getAdapter().isEnabled()||!BluetoothAdapter.checkBluetoothAddress(mac))return fail("Проверьте адрес OBD и Bluetooth");
   BluetoothDevice d=m.getAdapter().getRemoteDevice(mac);
   for(BluetoothDevice other:m.getConnectedDevices(BluetoothProfile.GATT))if(other.getAddress().equals(mac))return fail("OBD уже подключён другим клиентом");
   transport=ObdTransport.normalize(selectedTransport);
   if(ObdTransport.SPP.equals(transport))return startClassic(d);
   closed=false;state="Подключение Vgate BLE";gatt=d.connectGatt(ctx,false,callback,BluetoothDevice.TRANSPORT_LE);
   if(gatt==null)return fail("Не удалось открыть GATT");
   h.postDelayed(()->{if(!closed&&diagnostic==null&&!receivedSpeed)fail("Тайм-аут поиска скорости: "+protocol.detail);},180000);
   return true;
  }catch(Exception e){return fail("OBD: "+e.getClass().getSimpleName());}
 }
 private boolean startClassic(BluetoothDevice d)throws IOException{
  if(d.getBondState()!=BluetoothDevice.BOND_BONDED)return fail("Сначала сопрягите Vgate Classic в Android");
  final BluetoothSocket socket=d.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"));
  if(socket==null)return fail("Не удалось открыть SPP");
  spp=socket;closed=false;state="Подключение Vgate Classic / SPP";
  sppWriter=Executors.newSingleThreadExecutor(r->new Thread(r,"LPG-SPP-write"));
  sppReader=new Thread(()->{
   try{
    socket.connect();OutputStream out=socket.getOutputStream();
    h.post(()->{if(!closed&&spp==socket){sppOut=out;sendNext();}});
    InputStream in=socket.getInputStream();byte[] buf=new byte[256];int n;
    while((n=in.read(buf))!=-1){if(n==0)continue;byte[] data=Arrays.copyOf(buf,n);h.post(()->{if(!closed&&spp==socket)feed(data);});}
   }catch(IOException|RuntimeException ignored){}
   finally{try{socket.close();}catch(IOException ignored){}h.post(()->{if(!closed&&spp==socket)fail("Vgate Classic отключён");});}
  },"LPG-SPP-read");sppReader.start();
  h.postDelayed(()->{if(!closed&&spp==socket&&sppOut==null)fail("Тайм-аут подключения SPP");},18000);
  h.postDelayed(()->{if(!closed&&spp==socket&&diagnostic==null&&!receivedSpeed)fail("Тайм-аут поиска скорости: "+protocol.detail);},180000);
  return true;
 }
 private boolean fail(String reason){if(diagnostic!=null)diagnostic.transportLost(reason);close();state=reason;return false;}
 // Graceful stop for forced ISC mode: wait for the current ELM prompt,
 // then let the plan send only F3 and verify the flag before closing.
 void stopDiagnostic(String reason){if(diagnostic!=null&&diagnostic.actuator()){diagnostic.requestStop(reason);if(!closed&&pending==null)sendNext();}}

 void close(){releaseStream();if(diagnostic!=null&&diagnostic.actuator()&&!diagnostic.done())diagnostic.transportLost("Соединение закрыто до подтверждения");if(!closed&&diagnostic!=null&&diagnostic.mcd()&&"ATMA".equals(pending)){diagnostic.accept(pending,buffer.toString()+"\nMONITOR_INTERRUPTED",SystemClock.elapsedRealtime(),"partial capture");}closed=true;pending=null;stamp=0;speed=Double.NaN;BluetoothSocket socket=spp;spp=null;sppOut=null;if(socket!=null)try{socket.close();}catch(IOException ignored){}if(sppWriter!=null){sppWriter.shutdownNow();sppWriter=null;}if(sppReader!=null){sppReader.interrupt();sppReader=null;}BluetoothGatt g=gatt;gatt=null;if(g!=null){try{g.disconnect();}catch(Exception ignored){}try{g.close();}catch(Exception ignored){}}}
 private boolean current(BluetoothGatt g){return !closed&&gatt==g;}
 private final BluetoothGattCallback callback=new BluetoothGattCallback(){
  @Override public void onConnectionStateChange(BluetoothGatt g,int status,int newState){h.post(()->{if(!current(g))return;if(status!=0||newState==BluetoothProfile.STATE_DISCONNECTED){fail("OBD отключён");return;}if(newState==BluetoothProfile.STATE_CONNECTED&&!g.discoverServices())fail("Не удалось прочитать службы BLE");});}
  @Override public void onServicesDiscovered(BluetoothGatt g,int status){h.post(()->{if(!current(g))return;try{if(status!=0){fail("Не удалось прочитать службы BLE");return;}BluetoothGattService s=g.getService(SERVICE);tx=s==null?null:s.getCharacteristic(TX);rx=s==null?null:s.getCharacteristic(RX);if(!canWrite(tx)||!canNotify(rx)){tx=null;rx=null;for(BluetoothGattService service:g.getServices()){BluetoothGattCharacteristic w=null,r=null;for(BluetoothGattCharacteristic c:service.getCharacteristics()){if(w==null&&canWrite(c))w=c;if(r==null&&canNotify(c))r=c;}if(w!=null&&r!=null){tx=w;rx=r;break;}}}if(tx==null||rx==null||!g.setCharacteristicNotification(rx,true)){fail("Нет Vgate UART");return;}BluetoothGattDescriptor d=rx.getDescriptor(CCC);byte[] value=(rx.getProperties()&BluetoothGattCharacteristic.PROPERTY_NOTIFY)!=0?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;if(d==null)sendNext();else if(g.writeDescriptor(d,value)!=BluetoothStatusCodes.SUCCESS)fail("Не удалось включить уведомления");}catch(Exception e){fail("Ошибка BLE");}});}
  @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){h.post(()->{if(current(g)){if(status==0)sendNext();else fail("Ошибка подписки BLE");}});}
  @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] b){byte[] data=b.clone();h.post(()->{if(current(g)&&rx!=null&&rx.getUuid().equals(c.getUuid()))feed(data);});}
  @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){h.post(()->{if(current(g)&&status!=0)fail("Ошибка передачи OBD");});}
 };
 private static boolean canWrite(BluetoothGattCharacteristic c){return c!=null&&(c.getProperties()&(BluetoothGattCharacteristic.PROPERTY_WRITE|BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE))!=0;}
 private static boolean canNotify(BluetoothGattCharacteristic c){return c!=null&&(c.getProperties()&(BluetoothGattCharacteristic.PROPERTY_NOTIFY|BluetoothGattCharacteristic.PROPERTY_INDICATE))!=0;}
 private void sendNext(){
  if(closed||pending!=null)return;
  try{String cmd=diagnostic==null?protocol.command():diagnostic.command();if(cmd==null){if(diagnostic!=null){close();state="Диагностика завершена";}else fail(protocol.detail);return;}pending=cmd;lastSent=SystemClock.elapsedRealtime();state="Vgate "+transport+" • "+(diagnostic==null?protocol.label():diagnostic.stage())+" • "+cmd;final long id=++requestId;buffer.setLength(0);
   if(diagnostic!=null&&diagnostic.actuator()){
    // Persist a fail-safe warning BEFORE the activating bytes reach the adapter.
    if(IscActuatorPlan.ENTER.equals(cmd)){
     android.content.SharedPreferences p=ctx.getSharedPreferences("lpg",0);
     if(!p.edit().putBoolean(IscActuatorPlan.RELEASE_REQUIRED,true).commit()){fail("Не удалось записать защитный флаг; C3 не отправлен");return;}
     // Recheck manual conditions, STAG, timeout and cancellation before sending.
     if(!diagnostic.iscPrepareEnter(SystemClock.elapsedRealtime(),stagSample(p))){
      p.edit().putBoolean(IscActuatorPlan.RELEASE_REQUIRED,false).commit();
      pending=null;sendNext();return;
     }
    }
    diagnostic.beforeSend(cmd,lastSent);
   }
   byte[] bytes=(cmd+"\r").getBytes(StandardCharsets.US_ASCII);
   if(!write(bytes))return;
   boolean monitor=diagnostic!=null&&diagnostic.mcd()&&"ATMA".equals(cmd);
   if(monitor){diagnostic.beginCapture();streamAt=0;lastGood=null;}
   h.postDelayed(new Runnable(){public void run(){
    if(closed||pending==null||requestId!=id)return;
    if(!monitor){processReply("TIMEOUT");return;}
    long now=SystemClock.elapsedRealtime();
    long left=streaming()&&streamAt>0?streamAt+3500-now:diagnostic.remaining(now,lastSent);
    if(left>0){h.postDelayed(this,left);return;}
    // ELM monitor mode is stopped by one CR, not an ECU request.
    if(!write(new byte[]{13}))return;
    h.postDelayed(()->{
     if(!closed&&pending!=null&&requestId==id)processReply(buffer.toString()+"\nMONITOR_STOP_TIMEOUT");
    },2500);
   }},monitor?(streaming()?3500:20000):ElmSpeedProtocol.COMMAND_TIMEOUT);
  }catch(Exception e){fail("Ошибка запроса OBD");}
 }
 private boolean write(byte[] bytes){
  if(ObdTransport.SPP.equals(transport)){
   final OutputStream out=sppOut;final BluetoothSocket socket=spp;
   if(out==null||socket==null||sppWriter==null)return fail("SPP не готов");
   sppWriter.execute(()->{try{out.write(bytes);out.flush();}catch(IOException|RuntimeException e){h.post(()->{if(!closed&&spp==socket)fail("Ошибка передачи SPP");});}});
  }else{
   int kind=(tx.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE)!=0?BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT:BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
   if(gatt.writeCharacteristic(tx,bytes,kind)!=BluetoothStatusCodes.SUCCESS)return fail("OBD не принял запрос");
  }
  return true;
 }
 private void feed(byte[] data){
  if(closed||pending==null)return;buffer.append(new String(data,StandardCharsets.US_ASCII).replace("\u0000",""));
  if(buffer.length()>(diagnostic!=null&&diagnostic.mcd()&&"ATMA".equals(pending)?65536:4096)){fail("Переполнение ответа OBD");return;}
  if(streaming()&&"ATMA".equals(pending)){streamLines();return;}
  if(diagnostic!=null&&diagnostic.mcd()&&"ATMA".equals(pending))diagnostic.sample(buffer,SystemClock.elapsedRealtime(),stagSample(ctx.getSharedPreferences("lpg",0)));
  int end=buffer.indexOf(">");if(end<0)return;
  processReply(buffer.substring(0,end));
 }
 private static String stagSample(android.content.SharedPreferences p){
   long now=SystemClock.elapsedRealtime(),at=p.getLong("stag_at",0);
   String stag=at>0&&now-at>=0&&now-at<=3000?
    "STAG age="+(now-at)+"ms "+p.getString("stag_latest","").replace('\n',';')+
    " petrol_lph="+Double.longBitsToDouble(p.getLong("petrol_live_lph",Double.doubleToLongBits(Double.NaN))):
    "STAG no fresh sample";
   stag+=" petrol_profile=MD319791 petrol_factor="+PetrolModel.configuredMultiplier(Double.longBitsToDouble(p.getLong("petrol_factor",Double.doubleToLongBits(1))));
   return stag;
 }
 private void processReply(String reply){
  if(closed||pending==null)return;
  String cmd=pending;pending=null;buffer.setLength(0);
  if(diagnostic!=null){
   android.content.SharedPreferences p=ctx.getSharedPreferences("lpg",0);
   long now=SystemClock.elapsedRealtime();
   String stag=stagSample(p);
   diagnostic.accept(cmd,reply,now,stag);
   if(diagnostic.releaseVerified()&&p.getBoolean(IscActuatorPlan.RELEASE_REQUIRED,false))p.edit().putBoolean(IscActuatorPlan.RELEASE_REQUIRED,false).commit();
   if("TIMEOUT".equals(reply)){fail("Нет приглашения ELM; диагностика прервана");return;}
   long delay=diagnostic.nextDelayMillis();
   if(delay>150)state="Vgate "+transport+" • "+diagnostic.stage()+" • ожидание";
   h.postDelayed(this::sendNext,delay);return;
  }
  double v=protocol.accept(cmd,reply);
  state="Vgate "+transport+" • "+protocol.detail;
  ctx.getSharedPreferences("lpg",0).edit().putString("elm_detail",state).apply();
  if(Double.isFinite(v)){
   long now=SystemClock.elapsedRealtime();
   if(stamp>0&&now-stamp>0&&now-stamp<=3500)metres+=(speed+v)*0.5*(now-stamp)/3600.0;else if(stamp>0)gaps++;
   speed=v;stamp=now;receivedSpeed=true;
   ctx.getSharedPreferences("lpg",0).edit().putString(protocolKey,protocol.working).apply();
  }else if("010D".equals(cmd)||"2F".equals(cmd)){
   if(stamp>0)gaps++;stamp=0;speed=Double.NaN;
  }
  if(protocol.exhausted()){fail(state);return;}
  h.postDelayed(this::sendNext,Math.max(100,ElmSpeedProtocol.POLL_INTERVAL-(SystemClock.elapsedRealtime()-lastSent)));
 }
}
