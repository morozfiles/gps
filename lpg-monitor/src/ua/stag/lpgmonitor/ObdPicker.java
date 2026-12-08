package ua.stag.lpgmonitor;

import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Same paired Classic + BLE discovery as the navigator. Never opens a connection. */
@SuppressWarnings("MissingPermission")
final class ObdPicker {
 interface Selected {void accept(String address,String name,String transport);}
 private final Activity activity;
 private final Selected selected;
 private final String saved,savedName,savedTransport;
 private final Handler ui=new Handler(Looper.getMainLooper());
 private final LinkedHashMap<String,Entry> devices=new LinkedHashMap<>();
 private AlertDialog dialog;
 private ArrayAdapter<String> rows;
 private final ArrayList<Entry> ordered=new ArrayList<>();
 private TextView status;
 private BluetoothLeScanner scanner;
 private boolean scanning,closed,scanFailed;
 private final Runnable timeout=()->endScan();
 private static final class Entry {
  String address,name,transport;boolean paired,connected,nearby;int rssi=Integer.MIN_VALUE;
  Entry(String a,String n,String t){address=a;name=n;transport=t;}
  boolean preferred(){return ObdTransport.preferred(name);}
  String title(String saved){return name+" ["+(transport.equals("SPP")?"Classic / SPP":"BLE")+"]"+(ObdTransport.key(address,transport).equals(saved)?" • выбран":"")+"\n"+address+(connected?" • подключён":paired?" • сопряжён":"")+(nearby?" • найден рядом":"");}
 }
 ObdPicker(Activity a,String address,String name,String transport,Selected callback){activity=a;saved=address;savedName=name;savedTransport=ObdTransport.normalize(transport);selected=callback;}
 private boolean granted(String p){return activity.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}
 private void add(BluetoothDevice d,String advertised,boolean paired,boolean connected,boolean nearby,int rssi,String transport){
  if(d==null)return;
  try{
   String address=d.getAddress();if(!BluetoothAdapter.checkBluetoothAddress(address))return;
   // The Novacar STAG adapter is a different device, not an OBD gateway.
   if("14:2B:2F:D9:54:96".equalsIgnoreCase(address))return;
   String name=advertised;if(name==null||name.trim().isEmpty())name=d.getName();
   String key=ObdTransport.key(address,transport);Entry e=devices.get(key);
   if(e==null){e=new Entry(address,name==null||name.trim().isEmpty()?"Bluetooth без имени":name,transport);devices.put(key,e);}
   else if(name!=null&&!name.trim().isEmpty())e.name=name;
   e.paired|=paired;e.connected|=connected;e.nearby|=nearby;if(nearby)e.rssi=rssi;
  }catch(RuntimeException ignored){}
 }
 private void redraw(){
  if(closed||rows==null)return;
  ordered.clear();ordered.addAll(devices.values());
  ordered.sort(Comparator.<Entry>comparingInt(e->ObdTransport.key(e.address,e.transport).equals(ObdTransport.key(saved,savedTransport))?0:e.preferred()?1:2).thenComparing(e->e.name,String.CASE_INSENSITIVE_ORDER).thenComparing(e->e.address));
  rows.setNotifyOnChange(false);rows.clear();for(Entry e:ordered)rows.add(e.title(ObdTransport.key(saved,savedTransport)));rows.notifyDataSetChanged();
  status.setText(scanning?"Поиск BLE и сопряжённых Classic… Найдено: "+ordered.size():scanFailed?"Поиск BLE недоступен. Можно выбрать сопряжённый Classic (SPP).":"Устройств: "+ordered.size()+". Выберите Vgate / Android-Vlink (Classic) или BLE.");
 }
 private final ScanCallback callback=new ScanCallback(){
  @Override public void onScanResult(int type,ScanResult result){ui.post(()->{
   if(closed||!scanning)return;
   add(result.getDevice(),result.getScanRecord()==null?null:result.getScanRecord().getDeviceName(),false,false,true,result.getRssi(),ObdTransport.BLE);redraw();
  });}
  @Override public void onBatchScanResults(List<ScanResult> results){for(ScanResult r:results)onScanResult(0,r);}
  @Override public void onScanFailed(int error){ui.post(()->{if(closed)return;scanFailed=true;endScan();});}
 };
 void show(){
  if(BluetoothAdapter.checkBluetoothAddress(saved)){devices.put(ObdTransport.key(saved,savedTransport),new Entry(saved,savedName==null||savedName.isEmpty()?"Сохранённый OBD":savedName,savedTransport));}
  LinearLayout panel=new LinearLayout(activity);panel.setOrientation(1);panel.setPadding(20,10,20,6);
  status=new TextView(activity);panel.addView(status);
  ListView list=new ListView(activity);rows=new ArrayAdapter<>(activity,android.R.layout.simple_list_item_1,new ArrayList<String>());list.setAdapter(rows);
  int height=Math.min((int)(activity.getResources().getDisplayMetrics().heightPixels*0.48),Math.round(300*activity.getResources().getDisplayMetrics().density));
  panel.addView(list,new LinearLayout.LayoutParams(-1,Math.max(100,height)));
  TextView hint=new TextView(activity);hint.setText("Classic: сначала сопрягите адаптер в системных настройках Bluetooth, как в навигаторе. BLE: найдётся при поиске. Поиск не открывает соединений.");panel.addView(hint);
  dialog=new AlertDialog.Builder(activity).setTitle("Выбрать OBD-адаптер Vgate").setView(panel)
   .setNegativeButton("Отмена",null).setNeutralButton("Без OBD",(d,w)->{close();selected.accept("","",ObdTransport.BLE);})
   .setPositiveButton("Обновить поиск",null).create();
  dialog.setOnDismissListener(d->close());
  list.setOnItemClickListener((parent,v,position,id)->{if(position>=ordered.size())return;Entry e=ordered.get(position);close();selected.accept(e.address,e.name,e.transport);});
  dialog.show();dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->startSearch());startSearch();
 }
 private void startSearch(){
  endScan();if(closed)return;scanFailed=false;
  try{
   BluetoothManager manager=activity.getSystemService(BluetoothManager.class);
   BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
   if(adapter==null||!adapter.isEnabled()){scanFailed=true;redraw();status.setText("Включите основной Bluetooth магнитолы и нажмите «Обновить поиск».");return;}
   if(granted(android.Manifest.permission.BLUETOOTH_CONNECT)){
    for(BluetoothDevice d:adapter.getBondedDevices()){
     int type=d.getType();
     if(ObdTransport.classic(type))add(d,null,true,false,false,0,ObdTransport.SPP);
     if(ObdTransport.le(type))add(d,null,true,false,false,0,ObdTransport.BLE);
    }
    for(BluetoothDevice d:manager.getConnectedDevices(BluetoothProfile.GATT))add(d,null,false,true,false,0,ObdTransport.BLE);
   }
   if(!granted(android.Manifest.permission.BLUETOOTH_SCAN)){scanFailed=true;redraw();return;}
   scanner=adapter.getBluetoothLeScanner();if(scanner==null){scanFailed=true;redraw();return;}
   scanning=true;scanner.startScan(callback);
   ui.postDelayed(timeout,15000);
  }catch(RuntimeException e){scanFailed=true;endScan();}
  redraw();
 }
 private void endScan(){
  ui.removeCallbacks(timeout);
  boolean was=scanning;scanning=false;
  if(was&&scanner!=null)try{scanner.stopScan(callback);}catch(RuntimeException ignored){}
  scanner=null;redraw();
 }
 void close(){if(closed)return;closed=true;endScan();if(dialog!=null&&dialog.isShowing())dialog.dismiss();}
}
