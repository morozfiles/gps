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
 private static final String[] INIT={"ATZ","ATE0","ATL0","ATS0","ATH0","ATAT1","ATST96","ATSP3","ATAL","ATKW0","ATIIA01","ATIB15","ATSI"};
 private final Context ctx;private final Handler h;private BluetoothGatt gatt;private BluetoothGattCharacteristic tx,rx;
 private BluetoothSocket spp;private OutputStream sppOut;private ExecutorService sppWriter;private Thread sppReader;private String transport=ObdTransport.BLE;
 private boolean closed=true;private int step,miss;private String pending;private long requestId;private final StringBuilder buffer=new StringBuilder();
 private double speed=Double.NaN,metres;private long stamp,gaps;private String state="OBD не подключён";private final String epoch=UUID.randomUUID().toString();
 DirectObd(Context c,Handler handler){ctx=c;h=handler;}
 boolean isClosed(){return closed;} long sampleTime(){return stamp;}
 String epoch(){return epoch;} double metres(){return metres;} long gaps(){return gaps;}
 double speed(){return !closed&&stamp>0&&SystemClock.elapsedRealtime()-stamp<=3500?speed:Double.NaN;}
 String state(){return state;}
 boolean start(String mac,String selectedTransport){
  try{
   BluetoothManager m=ctx.getSystemService(BluetoothManager.class);
   if(m==null||m.getAdapter()==null||!m.getAdapter().isEnabled()||!BluetoothAdapter.checkBluetoothAddress(mac))return fail("Проверьте адрес OBD и Bluetooth");
   BluetoothDevice d=m.getAdapter().getRemoteDevice(mac);
   for(BluetoothDevice other:m.getConnectedDevices(BluetoothProfile.GATT))if(other.getAddress().equals(mac))return fail("OBD уже подключён другим клиентом");
   transport=ObdTransport.normalize(selectedTransport);
   if(ObdTransport.SPP.equals(transport))return startClassic(d);
   closed=false;state="Подключение Vgate BLE";gatt=d.connectGatt(ctx,false,callback,BluetoothDevice.TRANSPORT_LE);
   if(gatt==null)return fail("Не удалось открыть GATT");
   h.postDelayed(()->{if(!closed&&step<INIT.length)fail("Тайм-аут инициализации OBD");},45000);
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
  h.postDelayed(()->{if(!closed&&spp==socket&&step<INIT.length)fail("Тайм-аут инициализации SPP");},45000);
  return true;
 }
 private boolean fail(String reason){close();state=reason;return false;}
 void close(){closed=true;pending=null;stamp=0;speed=Double.NaN;BluetoothSocket socket=spp;spp=null;sppOut=null;if(socket!=null)try{socket.close();}catch(IOException ignored){}if(sppWriter!=null){sppWriter.shutdownNow();sppWriter=null;}if(sppReader!=null){sppReader.interrupt();sppReader=null;}BluetoothGatt g=gatt;gatt=null;if(g!=null){try{g.disconnect();}catch(Exception ignored){}try{g.close();}catch(Exception ignored){}}}
 private boolean current(BluetoothGatt g){return !closed&&gatt==g;}
 private final BluetoothGattCallback callback=new BluetoothGattCallback(){
  @Override public void onConnectionStateChange(BluetoothGatt g,int status,int newState){h.post(()->{if(!current(g))return;if(status!=0||newState==BluetoothProfile.STATE_DISCONNECTED){fail("OBD отключён");return;}if(newState==BluetoothProfile.STATE_CONNECTED&&!g.discoverServices())fail("Не удалось прочитать службы BLE");});}
  @Override public void onServicesDiscovered(BluetoothGatt g,int status){h.post(()->{if(!current(g))return;try{BluetoothGattService s=g.getService(SERVICE);if(status!=0||s==null){fail("Не найден Vgate 18F0");return;}tx=s.getCharacteristic(TX);rx=s.getCharacteristic(RX);if(tx==null||rx==null||!g.setCharacteristicNotification(rx,true)){fail("Нет Vgate UART");return;}BluetoothGattDescriptor d=rx.getDescriptor(CCC);byte[] value=(rx.getProperties()&BluetoothGattCharacteristic.PROPERTY_NOTIFY)!=0?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;if(d==null||g.writeDescriptor(d,value)!=BluetoothStatusCodes.SUCCESS)fail("Не удалось включить уведомления");}catch(Exception e){fail("Ошибка BLE");}});}
  @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){h.post(()->{if(current(g)){if(status==0)sendNext();else fail("Ошибка подписки BLE");}});}
  @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] b){byte[] data=b.clone();h.post(()->{if(current(g)&&RX.equals(c.getUuid()))feed(data);});}
  @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){h.post(()->{if(current(g)&&status!=0)fail("Ошибка передачи OBD");});}
 };
 private void sendNext(){
  if(closed||pending!=null)return;
  try{String cmd=step<INIT.length?INIT[step]:"2F";pending=cmd;final long id=++requestId;buffer.setLength(0);byte[] bytes=(cmd+"\r").getBytes(StandardCharsets.US_ASCII);
   if(ObdTransport.SPP.equals(transport)){
    final OutputStream out=sppOut;final BluetoothSocket socket=spp;
    if(out==null||socket==null||sppWriter==null){fail("SPP не готов");return;}
    sppWriter.execute(()->{try{out.write(bytes);out.flush();}catch(IOException|RuntimeException e){h.post(()->{if(!closed&&spp==socket)fail("Ошибка передачи SPP");});}});
   }else{
    int kind=(tx.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE)!=0?BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT:BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
    if(gatt.writeCharacteristic(tx,bytes,kind)!=BluetoothStatusCodes.SUCCESS){fail("OBD не принял запрос");return;}
   }
   h.postDelayed(()->{if(!closed&&pending!=null&&requestId==id)fail("Тайм-аут OBD");},4000);
  }catch(Exception e){fail("Ошибка запроса OBD");}
 }
 private void feed(byte[] data){
  if(pending==null)return;buffer.append(new String(data,StandardCharsets.US_ASCII));
  if(buffer.length()>4096){fail("Переполнение ответа OBD");return;}
  int end=buffer.indexOf(">");if(end<0)return;
  String cmd=pending,reply=buffer.substring(0,end).toUpperCase(Locale.ROOT);pending=null;buffer.setLength(0);
  boolean error=reply.contains("ERROR")||reply.contains("NO DATA")||reply.contains("TIMEOUT")||reply.contains("UNABLE")||reply.contains("BUS INIT: ERROR")||reply.contains("STOPPED")||reply.trim().equals("?");
  if(step<INIT.length){if(error){fail("Не принят "+cmd);return;}step++;h.postDelayed(this::sendNext,200);return;}
  Matcher m=Pattern.compile("(?<![0-9A-F])2F[ :]*([0-9A-F]{2})(?![0-9A-F])").matcher(reply);
  if(!error&&m.find()){
   double v=Integer.parseInt(m.group(1),16)*2.0;long now=SystemClock.elapsedRealtime();
   if(v<=180){if(stamp>0&&now-stamp>0&&now-stamp<=3500)metres+=(speed+v)*0.5*(now-stamp)/3600.0;else if(stamp>0)gaps++;speed=v;stamp=now;miss=0;state="Vgate "+(ObdTransport.SPP.equals(transport)?"Classic / SPP":"BLE")+" • MUT 2F";}else error=true;
  }else error=true;
  if(error){if(stamp>0)gaps++;stamp=0;speed=Double.NaN;if(++miss>=3){fail("Нет валидной скорости MUT");return;}}
  h.postDelayed(this::sendNext,600);
 }
}
