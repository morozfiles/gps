package ua.stag.lpgmonitor;
import android.app.*;
import android.os.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.bluetooth.BluetoothAdapter;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;

public final class MainActivity extends Activity {
 private android.content.SharedPreferences prefs;
 private LinearLayout root,details;
 private TextView mean,instant,meanTitle,status,telemetry,calStatus,history;
 private EditText km,litres,reference,sessionLitres;
 private Button connect,stop;
 private boolean visible;
 private int pendingMode=-1;
 private String pendingMac;
 private final Handler ui=new Handler(Looper.getMainLooper());
 private final int GREEN=0xff6be39c;
 private final Runnable refreshTask=new Runnable(){public void run(){if(visible){refresh();ui.postDelayed(this,1000);}}};
 private TextView label(LinearLayout parent,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(0,6,0,6);parent.addView(t);return t;}
 private Button button(LinearLayout parent,String s){Button b=new Button(this);b.setText(s);parent.addView(b);return b;}
 private EditText number(LinearLayout parent,String hint){EditText e=new EditText(this);e.setHint(hint);e.setInputType(8194);e.setSingleLine(true);parent.addView(e);return e;}
 private TextView tile(LinearLayout parent,String heading){LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);panel.setGravity(Gravity.CENTER);panel.setPadding(14,20,14,20);android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(0xff1f2b33);bg.setCornerRadius(18);panel.setBackground(bg);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(6,6,6,6);parent.addView(panel,lp);TextView h=label(panel,heading,18);if(heading.equals("СРЕДНИЙ РАСХОД"))meanTitle=h;h.setGravity(Gravity.CENTER);TextView v=label(panel,"—",46);v.setTextColor(GREEN);v.setGravity(Gravity.CENTER);return v;}
 @Override public void onCreate(Bundle b){super.onCreate(b);prefs=getSharedPreferences("lpg",0);
  ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(24,12,24,24);root.setBackgroundColor(0xff12181c);scroll.addView(root);setContentView(scroll);
  label(root,"STAG LPG Monitor • 0.10",26).setTextColor(GREEN);
  LinearLayout dash=new LinearLayout(this);dash.setOrientation(0);root.addView(dash);
  mean=tile(dash,"СРЕДНИЙ РАСХОД");instant=tile(dash,"МГНОВЕННЫЙ РАСХОД");
  status=label(root,"Соединения выключены",17);
  LinearLayout buttons=new LinearLayout(this);buttons.setOrientation(0);root.addView(buttons);
  connect=new Button(this);connect.setText("Подключить");buttons.addView(connect,new LinearLayout.LayoutParams(0,-2,1));connect.setOnClickListener(v->choose());
  stop=new Button(this);stop.setText("Отключить всё");buttons.addView(stop,new LinearLayout.LayoutParams(0,-2,1));stop.setOnClickListener(v->stopAll());
  button(root,"Калибровка и настройки").setOnClickListener(v->details.setVisibility(details.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
  details=new LinearLayout(this);details.setOrientation(1);details.setVisibility(View.GONE);root.addView(details);
  telemetry=label(details,"Нет телеметрии",17);
  button(details,"Сохранить журнал STAG").setOnClickListener(v->{if(StagMonitorService.active){toast("Сначала остановите STAG");return;}if(!getFileStreamPath(StagMonitorService.JOURNAL).exists()){toast("Нет журнала");return;}Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"STAG-telemetry.txt");startActivityForResult(i,2);});
  label(details,"Калибровка Barracuda 120",22).setTextColor(GREEN);
  calStatus=label(details,"",16);
  label(details,"Поправка предварительной оценки (не калибровка). 42,6% — ориентир 1,3 вместо 3,05 л/ч. Влияет только до настоящей калибровки.",15);
  EditText estimateFactor=number(details,"Поправка оценки, %");
  estimateFactor.setText(String.format(Locale.ROOT,"%.3f",100*num("estimate_factor",FuelModel.DEFAULT_ESTIMATE_FACTOR)));
  button(details,"Сохранить поправку оценки").setOnClickListener(v->{try{double factor=value(estimateFactor)/100;if(factor<0.05||factor>3)throw new IllegalArgumentException();prefs.edit().putLong("estimate_factor",Double.doubleToLongBits(factor)).apply();refresh();}catch(Exception e){toast("Введите поправку от 5 до 300%");}});
  label(details,"Для калибровки остановите чтение. Введите независимо измеренный средний расход в л/ч за тот же стабильный сеанс на газу, либо фактически израсходованные литры за весь записанный сеанс без пропусков. Это эмпирическая модель, не заводской измеритель.",15);
  reference=number(details,"Эталонный средний расход, л/ч");
  button(details,"Калибровать по л/ч").setOnClickListener(v->{try{checkSession(true);double c=FuelModel.calibrate(value(reference),num("stag_exposure",0)/num("stag_seconds",0));saveCoef(c);reference.setText("");}catch(Exception e){toast("Нужны эталон и полный стабильный сеанс на газу");}});
  sessionLitres=number(details,"Фактические литры за весь сеанс");
  button(details,"Калибровать по литрам").setOnClickListener(v->{try{checkSession(false);double l=value(sessionLitres);if(l<=0||l>1000)throw new IllegalArgumentException();saveCoef(l/num("stag_exposure",0));sessionLitres.setText("");}catch(Exception e){toast("Нужны литры за тот же полный сеанс без пропусков");}});
  button(details,"Сбросить калибровку").setOnClickListener(v->{prefs.edit().remove("coef").apply();refresh();});
  label(details,"Фактический расход по заправкам",22).setTextColor(GREEN);
  km=number(details,"Пробег, км");litres=number(details,"Заправлено, л");
  button(details,"Подставить пробег OBD").setOnClickListener(v->{double d=num("obd_m",0)/1000;if(d<=0||prefs.getLong("obd_gaps",0)>0){toast("Пробег OBD неполный; введите показания одометра");return;}km.setText(String.format(Locale.ROOT,"%.3f",d));});
  button(details,"Сохранить заправку").setOnClickListener(v->saveFill());
  history=label(details,"",16);
  button(details,"Сбросить пробег OBD").setOnClickListener(v->{if(ObdMonitorService.active||StagMonitorService.active){toast("Сначала отключите всё");return;}prefs.edit().remove("obd_m").remove("obd_gaps").apply();refresh();});
  button(details,"Очистить историю заправок").setOnClickListener(v->new AlertDialog.Builder(this).setMessage("Удалить историю заправок?").setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w)->{prefs.edit().remove("fills").apply();refresh();}).show());
  label(details,"До калибровки слева мгновенные л/100 км при свежей скорости, справа всегда л/ч по STAG. Знак ≈ обозначает грубую оценку. После калибровки слева средний за совпадающие интервалы STAG и OBD. Без скорости л/100 км недоступны. При остановке текущие показания скрываются.",14);
  refresh();
 }
 @Override protected void onStart(){super.onStart();visible=true;ui.removeCallbacks(refreshTask);ui.post(refreshTask);}
 @Override protected void onStop(){visible=false;ui.removeCallbacks(refreshTask);super.onStop();}
 private void choose(){
  if(StagMonitorService.active){toast("STAG уже работает; для смены режима сначала отключите всё");return;}
  new AlertDialog.Builder(this).setTitle("Подключить").setItems(new String[]{"STAG + OBD навигатора","STAG + собственный Vgate BLE","Только STAG (л/ч)"},(d,i)->{
   if(i==1){if(ObdMonitorService.active){toast("Сначала отключите текущий OBD");return;}EditText mac=new EditText(this);mac.setSingleLine(true);mac.setHint("AA:BB:CC:DD:EE:FF");mac.setText(prefs.getString("direct_mac",""));new AlertDialog.Builder(this).setTitle("Vgate iCar Pro 2S").setMessage("Остановите навигатор и другие клиенты OBD. Введите BLE MAC своего адаптера.").setView(mac).setNegativeButton("Отмена",null).setPositiveButton("Далее",(x,y)->{String a=mac.getText().toString().trim().toUpperCase(Locale.ROOT);if(!BluetoothAdapter.checkBluetoothAddress(a)){toast("Неверный MAC");return;}prefs.edit().putString("direct_mac",a).apply();confirm(i,a);}).show();}
   else confirm(i,null);
  }).show();
 }
 private void confirm(int mode,String mac){new AlertDialog.Builder(this).setTitle("Фоновый STAG").setMessage("Первое включение новой версии выполните на стоянке. Не запускайте параллельно диагностику STAG в Remote Agent. Чтение продолжится при сворачивании; при потере связи или изменении USB оно остановится. Освобождение второго Bluetooth ещё не проверено на этой версии.").setNegativeButton("Отмена",null).setPositiveButton("Подключить",(d,w)->requestStart(mode,mac)).show();}
 private void requestStart(int mode,String mac){
  ArrayList<String> permissions=new ArrayList<>();
  if(checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)permissions.add("android.permission.POST_NOTIFICATIONS");
  if(mode==1&&checkSelfPermission("android.permission.BLUETOOTH_CONNECT")!=PackageManager.PERMISSION_GRANTED)permissions.add("android.permission.BLUETOOTH_CONNECT");
  if(!permissions.isEmpty()){pendingMode=mode;pendingMac=mac;requestPermissions(permissions.toArray(new String[0]),51);return;}
  startMode(mode,mac);
 }
 @Override public void onRequestPermissionsResult(int request,String[] p,int[] results){super.onRequestPermissionsResult(request,p,results);if(request!=51)return;int mode=pendingMode;String mac=pendingMac;pendingMode=-1;pendingMac=null;for(int r:results)if(r!=PackageManager.PERMISSION_GRANTED){toast("Доступ не предоставлен");return;}if(mode>=0&&visible)startMode(mode,mac);}
 private void startMode(int mode,String mac){
  try{if(mode!=2&&!ObdMonitorService.active){Intent i=new Intent(this,ObdMonitorService.class);if(mode==1)i.putExtra("direct_address",mac);startForegroundService(i);}
   startForegroundService(new Intent(this,StagMonitorService.class));status.setText("Подключение...");
  }catch(Exception e){toast("Не удалось запустить: "+e.getClass().getSimpleName());}
 }
 private void stopAll(){if(StagMonitorService.active)startService(new Intent(this,StagMonitorService.class).setAction(StagMonitorService.STOP));stopService(new Intent(this,ObdMonitorService.class));instant.setText("—");status.setText("Остановка соединений...");}
 private double num(String key,double def){return Double.longBitsToDouble(prefs.getLong(key,Double.doubleToLongBits(def)));}
 private double value(EditText e){double x=Double.parseDouble(e.getText().toString().trim().replace(',','.'));if(!Double.isFinite(x))throw new IllegalArgumentException();return x;}
 private String fmt(double x){return String.format(Locale.forLanguageTag("ru"),"%.2f",x);}
 private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
 private void checkSession(boolean gasOnly){double seconds=num("stag_seconds",0);if(StagMonitorService.active||seconds<10||num("stag_gaps",0)>1||num("stag_exposure",0)<=0||(gasOnly&&num("stag_gas_seconds",0)<seconds-0.001))throw new IllegalArgumentException();}
 private void saveCoef(double c){if(!(c>0)||!Double.isFinite(c))throw new IllegalArgumentException();prefs.edit().putLong("coef",Double.doubleToLongBits(c)).apply();refresh();}
 private JSONArray fills(){try{return new JSONArray(prefs.getString("fills","[]"));}catch(Exception e){return new JSONArray();}}
 private void saveFill(){try{double k=value(km),l=value(litres);Decoder.average(l,k);if(k>100000||l>10000)throw new IllegalArgumentException();JSONArray a=fills();a.put(new JSONObject().put("km",k).put("l",l));prefs.edit().putString("fills",a.toString()).apply();km.setText("");litres.setText("");refresh();}catch(Exception e){toast("Проверьте пробег и литры");}}
 private void refresh(){
  double saved=num("coef",0);boolean calibrated=FuelModel.calibrated(saved);double c=FuelModel.effectiveCoefficient(saved,num("estimate_factor",FuelModel.DEFAULT_ESTIMATE_FACTOR));
  long now=SystemClock.elapsedRealtime(),age=now-prefs.getLong("stag_at",0),obdAge=now-prefs.getLong("obd_at",0);
  boolean stag=StagMonitorService.active,obd=ObdMonitorService.active;
  double speed=num("obd_speed",Double.NaN),flow=FuelModel.lph(c,num("stag_rate",Double.NaN));
  boolean fresh=stag&&age>=0&&age<=3000&&prefs.getLong("stag_at",0)>0;
  boolean speedFresh=obd&&obdAge>=0&&obdAge<=3500&&Double.isFinite(speed)&&speed>=0&&speed<=250;
  if(fresh&&Double.isFinite(flow))instant.setText((calibrated?"":"≈ ")+fmt(flow)+" л/ч");else instant.setText("— л/ч");
  double distance=num("trip_metres",0),exposure=num("trip_exposure",0),uncovered=num("trip_uncovered",0);
  double tripMean=calibrated&&distance>=100?100000*exposure*c/distance:Double.NaN;
  JSONArray a=fills();double k=0,l=0;StringBuilder h=new StringBuilder("История заправок\n");
  for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o==null)continue;double x=o.optDouble("km"),y=o.optDouble("l");if(!Double.isFinite(x)||!Double.isFinite(y)||x<=0||y<0)continue;k+=x;l+=y;if(i>=a.length()-10)h.append(fmt(x)).append(" км / ").append(fmt(y)).append(" л = ").append(fmt(Decoder.average(y,x))).append(" л/100 км\n");}
  String meanLabel;
  if(!calibrated){
   meanTitle.setText("МГНОВЕННЫЙ • ОЦЕНКА");
   double per100=fresh&&speedFresh?FuelModel.instantPer100(flow,speed):Double.NaN;
   mean.setText(Double.isFinite(per100)?"≈ "+fmt(per100)+" л/100 км":"— л/100 км");
   meanLabel=Double.isFinite(per100)?"До калибровки: мгновенная оценка":!fresh?"До калибровки: ожидание STAG":"До калибровки: нужна скорость от 3 км/ч";
  }else{
   meanTitle.setText("СРЕДНИЙ РАСХОД");
   if(Double.isFinite(tripMean)){mean.setText(fmt(tripMean)+" л/100 км");meanLabel=uncovered>1?"Средний: частичный расчёт":"Средний: расчёт за сеанс";}
   else if(k>0){mean.setText(fmt(Decoder.average(l,k))+" л/100 км");meanLabel="Средний: по заправкам";}
   else{mean.setText("— л/100 км");meanLabel="Средний: нужен пробег";}
  }
  String ss=prefs.getString("stag_state","STAG выключен");
  if(stag&&!fresh&&prefs.getLong("stag_at",0)>0)ss+=" • данные устарели";
  String os=obd?prefs.getString("obd_state","OBD подключение"):"OBD выключен";
  status.setText(ss+"\n"+os+(speedFresh?" • "+fmt(speed)+" км/ч":"")+"\n"+meanLabel+" • учтено "+fmt(distance/1000)+" км");
  telemetry.setText(prefs.getString("stag_latest","Нет кадров")+"\nКадров: "+prefs.getInt("stag_frames",0)+" • учтено STAG: "+fmt(num("stag_seconds",0))+" с\nПропуски STAG: "+fmt(num("stag_gaps",0))+" с • несовпадение STAG/OBD: "+fmt(uncovered)+" с\nПробег OBD: "+fmt(num("obd_m",0)/1000)+" км");
  calStatus.setText(calibrated?"Коэффициент сохранён • расчётные литры за сеанс: "+fmt(c*num("stag_exposure",0)):"До калибровки: грубая оценка ≈ с поправкой по ожидаемому холостому ходу. Это не измеренный расход; при нагрузке возможна существенная ошибка.");
  history.setText(h.toString());
 }
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==2&&result==RESULT_OK&&data!=null&&data.getData()!=null){try(InputStream in=openFileInput(StagMonitorService.JOURNAL);OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException();byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);toast("Журнал сохранён");}catch(Exception e){toast("Не удалось сохранить журнал");}}}
}
