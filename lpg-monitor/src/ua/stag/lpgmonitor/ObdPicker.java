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

/** Foreground-only BLE discovery. Never pairs or opens a GATT connection. */
@SuppressWarnings("MissingPermission")
final class ObdPicker {
 interface Selected {void accept(String address,String name);}
 private final Activity activity;
 private final Selected selected;
 private final String saved,savedName;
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
  String address,name;boolean paired,connected,nearby;int rssi=Integer.MIN_VALUE;
  Entry(String a,String n){address=a;name=n;}
  boolean preferred(){String s=name.toLowerCase(Locale.ROOT);return s.contains("vgate")||s.contains("icar")||s.contains("obd")||s.contains("elm327");}
  String title(String saved){return name+(address.equals(saved)?" • выбран":"")+"\n"+address+(connected?" • подключён":paired?" • сопряжён":"")+(nearby?" • найден рядом":"");}
 }
 ObdPicker(Activity a,String address,String name,Selected callback){activity=a;saved=address;savedName=name;selected=callback;}
 private boolean granted(String p){return activity.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}
 private void add(BluetoothDevice d,String advertised,boolean paired,boolean connected,boolean nearby,int rssi){
  if(d==null)return;
  try{
   String address=d.getAddress();if(!BluetoothAdapter.checkBluetoothAddress(address))return;
   // The Novacar STAG adapter is a different device, not an OBD gateway.
   if("14:2B:2F:D9:54:96".equalsIgnoreCase(address))return;
   if(d.getType()==BluetoothDevice.DEVICE_TYPE_CLASSIC&&!nearby)return;
   String name=advertised;if(name==null||name.trim().isEmpty())name=d.getName();
   Entry e=devices.get(address);
   if(e==null){e=new Entry(address,name==null||name.trim().isEmpty()?"Bluetooth LE":name);devices.put(address,e);}
   else if(name!=null&&!name.trim().isEmpty())e.name=name;
   e.paired|=paired;e.connected|=connected;e.nearby|=nearby;if(nearby)e.rssi=rssi;
  }catch(RuntimeException ignored){}
 }
 private void redraw(){
  if(closed||rows==null)return;
  ordered.clear();ordered.addAll(devices.values());
  ordered.sort(Comparator.<Entry>comparingInt(e->e.address.equals(saved)?0:e.preferred()?1:2).thenComparing(e->e.name,String.CASE_INSENSITIVE_ORDER).thenComparing(e->e.address));
  rows.setNotifyOnChange(false);rows.clear();for(Entry e:ordered)rows.add(e.title(saved));rows.notifyDataSetChanged();
  status.setText(scanning?"Поиск BLE… Найдено: "+ordered.size():scanFailed?"Поиск BLE недоступен. Можно выбрать сохранённое или сопряжённое устройство.":"Устройств: "+ordered.size()+". Выберите Vgate / iCar Pro BLE.");
 }
 private final ScanCallback callback=new ScanCallback(){
  @Override public void onScanResult(int type,ScanResult result){ui.post(()->{
   if(closed||!scanning)return;
   add(result.getDevice(),result.getScanRecord()==null?null:result.getScanRecord().getDeviceName(),false,false,true,result.getRssi());redraw();
  });}
  @Override public void onBatchScanResults(List<ScanResult> results){for(ScanResult r:results)onScanResult(0,r);}
  @Override public void onScanFailed(int error){ui.post(()->{if(closed)return;scanFailed=true;endScan();});}
 };
 void show(){
  if(BluetoothAdapter.checkBluetoothAddress(saved)){devices.put(saved,new Entry(saved,savedName==null||savedName.isEmpty()?"Сохранённый OBD":savedName));}
  LinearLayout panel=new LinearLayout(activity);panel.setOrientation(1);panel.setPadding(20,10,20,6);
  status=new TextView(activity);panel.addView(status);
  ListView list=new ListView(activity);rows=new ArrayAdapter<>(activity,android.R.layout.simple_list_item_1,new ArrayList<String>());list.setAdapter(rows);
  int height=Math.min((int)(activity.getResources().getDisplayMetrics().heightPixels*0.48),Math.round(300*activity.getResources().getDisplayMetrics().density));
  panel.addView(list,new LinearLayout.LayoutParams(-1,Math.max(100,height)));
  TextView hint=new TextView(activity);hint.setText("Поиск не подключается к устройствам и не прерывает работу навигатора. Выбирайте только ваш OBD-адаптер.");panel.addView(hint);
  dialog=new AlertDialog.Builder(activity).setTitle("Выбрать OBD-адаптер Vgate").setView(panel)
   .setNegativeButton("Отмена",null).setNeutralButton("Без OBD",(d,w)->{close();selected.accept("","");})
   .setPositiveButton("Обновить поиск",null).create();
  dialog.setOnDismissListener(d->close());
  list.setOnItemClickListener((parent,v,position,id)->{if(position>=ordered.size())return;Entry e=ordered.get(position);close();selected.accept(e.address,e.name);});
  dialog.show();dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->startSearch());startSearch();
 }
 private void startSearch(){
  endScan();if(closed)return;scanFailed=false;
  try{
   BluetoothManager manager=activity.getSystemService(BluetoothManager.class);
   BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
   if(adapter==null||!adapter.isEnabled()){scanFailed=true;redraw();status.setText("Включите основной Bluetooth магнитолы и нажмите «Обновить поиск».");return;}
   if(granted(android.Manifest.permission.BLUETOOTH_CONNECT)){
    for(BluetoothDevice d:adapter.getBondedDevices())add(d,null,true,false,false,0);
    for(BluetoothDevice d:manager.getConnectedDevices(BluetoothProfile.GATT))add(d,null,false,true,false,0);
   }
   if(!granted(android.Manifest.permission.BLUETOOTH_SCAN)){scanFailed=true;redraw();return;}
   scanner=adapter.getBluetoothLeScanner();if(scanner==null){scanFailed=true;redraw();return;}
   scanning=true;scanner.startScan(null,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback);
   ui.postDelayed(timeout,10000);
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
