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
 private TextView mean,instant,gasTotal,petrolMean,petrolInstant,petrolTotal,status,journeyLabel,priceLabel,telemetry,calStatus,history;
 private EditText km,litres,reference,sessionLitres,petrolFactor;
 private Button connect,stop;
 private boolean visible;
 private ObdPicker obdPicker;
 private boolean pickerForStart;
 private TextView gatewayLabel,clockStatus;
 private Switch clockSwitch;
 private int pendingMode=-1;
 private String pendingMac;
 private final Handler ui=new Handler(Looper.getMainLooper());
 private final int GREEN=0xff6be39c;
 private final Runnable refreshTask=new Runnable(){public void run(){if(visible){refresh();ui.postDelayed(this,1000);}}};
 private TextView label(LinearLayout parent,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(0,6,0,6);parent.addView(t);return t;}
 private Button button(LinearLayout parent,String s){Button b=new Button(this);b.setText(s);parent.addView(b);return b;}
 private EditText number(LinearLayout parent,String hint){EditText e=new EditText(this);e.setHint(hint);e.setInputType(8194);e.setSingleLine(true);parent.addView(e);return e;}
 private TextView tile(LinearLayout parent,String heading){LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);panel.setGravity(Gravity.CENTER);panel.setPadding(14,20,14,20);android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(0xff1f2b33);bg.setCornerRadius(18);panel.setBackground(bg);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(6,6,6,6);parent.addView(panel,lp);TextView h=label(panel,heading,16);h.setGravity(Gravity.CENTER);TextView v=label(panel,"—",36);v.setTextColor(GREEN);v.setGravity(Gravity.CENTER);return v;}
 @Override public void onCreate(Bundle b){super.onCreate(b);prefs=getSharedPreferences("lpg",0);BootStart.checkNewBoot(this,prefs);if(prefs.getInt("gc_model",0)!=1){prefs.edit().remove("stag_rate").remove("stag_at").remove("stag_exposure").remove("stag_seconds").remove("stag_gaps").remove("stag_gas_seconds").remove("stag_frames").remove("stag_latest").remove("trip_exposure").remove("trip_metres").remove("trip_seconds").remove("trip_uncovered").putString("stag_state","STAG выключен").putInt("gc_model",1).apply();}
  ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(24,12,24,24);root.setBackgroundColor(0xff12181c);scroll.addView(root);setContentView(scroll);
  label(root,"STAG LPG Monitor • 0.48",26).setTextColor(GREEN);
  LinearLayout dash=new LinearLayout(this);dash.setOrientation(0);root.addView(dash);
  instant=tile(dash,"ГАЗ • МГНОВЕННЫЙ");mean=tile(dash,"ГАЗ • СРЕДНИЙ");gasTotal=tile(dash,"ГАЗ • ВСЕГО ЛИТРОВ");
  LinearLayout petrolDash=new LinearLayout(this);petrolDash.setOrientation(0);root.addView(petrolDash);
  petrolInstant=tile(petrolDash,"БЕНЗИН • МГНОВЕННЫЙ (≈)");petrolMean=tile(petrolDash,"БЕНЗИН • СРЕДНИЙ (≈)");petrolTotal=tile(petrolDash,"БЕНЗИН • ВСЕГО ЛИТРОВ (≈)");
  petrolInstant.setTextColor(0xffffc56a);petrolMean.setTextColor(0xffffc56a);petrolTotal.setTextColor(0xffffc56a);
  journeyLabel=label(root,"Стоимость поездки: — грн",24);journeyLabel.setTextColor(GREEN);
  Switch showCost=new Switch(this);
  showCost.setText("Показывать стоимость в трее");
  showCost.setTextSize(18);
  showCost.setPadding(8,6,8,6);
  showCost.setChecked(prefs.getBoolean(FuelBarService.SHOW_COST,false));
  root.addView(showCost,new LinearLayout.LayoutParams(-1,-2));
  showCost.setOnCheckedChangeListener((v,checked)->{
   if(!prefs.edit().putBoolean(FuelBarService.SHOW_COST,checked).commit()){
    toast("Не удалось сохранить настройку. Повторите попытку.");
   }
  });
  priceLabel=label(root,"",14);
  status=label(root,"Соединения выключены",17);
  LinearLayout buttons=new LinearLayout(this);buttons.setOrientation(0);root.addView(buttons);
  connect=new Button(this);connect.setText("Подключить");buttons.addView(connect,new LinearLayout.LayoutParams(0,-2,1));connect.setOnClickListener(v->choose());
  stop=new Button(this);stop.setText("Отключить всё");buttons.addView(stop,new LinearLayout.LayoutParams(0,-2,1));stop.setOnClickListener(v->stopAll());
  Button reset=button(root,"Сбросить средний расход (л/100 км)");
  reset.setMinHeight(Math.round(68*getResources().getDisplayMetrics().density));
  reset.setMinimumHeight(Math.round(68*getResources().getDisplayMetrics().density));
  reset.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff1976d2));
  reset.setTextColor(0xffffffff);
  reset.setOnClickListener(v->{
   if(StagMonitorService.resetAverage(prefs)){toast("Средний расход и накопленные литры газа и бензина сброшены. Новый период 48 часов.");refresh();}
   else toast("Не удалось сохранить сброс. Повторите попытку.");
  });
  button(root,"Калибровка и настройки").setOnClickListener(v->details.setVisibility(details.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
  clockSwitch=new Switch(this);clockSwitch.setText("Защита времени Украины");clockSwitch.setTextSize(19);clockSwitch.setPadding(8,14,8,10);clockSwitch.setChecked(ClockGuardService.enabled(prefs));root.addView(clockSwitch,new LinearLayout.LayoutParams(-1,-2));
  clockStatus=label(root,"",14);
  clockSwitch.setOnCheckedChangeListener((v,checked)->{
   if(checked==ClockGuardService.enabled(prefs))return;
   prefs.edit().putBoolean(ClockGuardService.KEY,checked).commit();
   ClockGuardService.ensure(this);
   if(checked)toast("Системное время по сети, часовой пояс Украина. Разрешите root при запросе.");
   refresh();
  });
  details=new LinearLayout(this);details.setOrientation(1);details.setVisibility(View.GONE);root.addView(details);
  gatewayLabel=label(details,"",16);
  button(details,"Выбрать OBD-адаптер Vgate").setOnClickListener(v->openGateway(false));
  button(details,"Расход в верхней панели").setOnClickListener(v->configureBar());
  CheckBox boot=new CheckBox(this);boot.setText("Автозапуск после перезагрузки магнитолы");boot.setChecked(prefs.getBoolean(BootStart.KEY,false));details.addView(boot);
  boot.setOnCheckedChangeListener((v,checked)->{
   android.content.SharedPreferences.Editor e=prefs.edit().putBoolean(BootStart.KEY,checked);
   if(checked)e.putBoolean("bar_enabled",true);
   e.commit();
   if(checked)toast("После загрузки: STAG + скорость. Для верхней панели нужна включённая служба специальных возможностей.");
  });
  label(details,"Автозапуск выключен по умолчанию. При включении запускает STAG и источники скорости в фоне, включает настройку верхней панели. Vgate подключается только при необходимости и не отбирается у навигатора. Отключить всё — до следующей загрузки. Чтобы запретить запуск и после перезагрузки, снимите галочку.",14);
  button(details,"Разрешение GPS для автозапуска").setOnClickListener(v->{
   new AlertDialog.Builder(this).setMessage("Для GPS сразу после загрузки Android может требовать доступ к геолокации «Разрешать всегда». Это необязательно: без него останутся OBD и навигатор. Разрешение меняется только вами в настройках Android.").setNegativeButton("Отмена",null).setPositiveButton("Настройки",(d,w)->{try{startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));}catch(Exception ex){toast("Откройте разрешения приложения вручную");}}).show();
  });
  telemetry=label(details,"Нет телеметрии",17);
  button(details,"Сохранить журнал STAG в Download (TXT)").setOnClickListener(v->exportJournal(false));
  button(details,"Поделиться журналом STAG (TXT)").setOnClickListener(v->exportJournal(true));
  label(details,"Калибровка расхода STAG",22).setTextColor(GREEN);
  calStatus=label(details,"",16);
  label(details,"Расход по алгоритму STAG Gas Computer 0.60.1: PID 0x67, конфигурация 0x7C из журнала вашего блока от 05.12.2026 (1395177 / 45). Настройки блока не изменяются.",15);
  label(details,"Дополнительная локальная калибровка необязательна. Если параметры расхода менялись в штатном STAG, сохранённая конфигурация может устареть. Для дополнительной калибровки остановите чтение и введите эталон за тот же сеанс.",15);
  reference=number(details,"Эталонный средний расход, л/ч");
  button(details,"Калибровать по л/ч").setOnClickListener(v->{try{checkSession(true);double c=FuelModel.calibrate(value(reference),num("stag_exposure",0)/num("stag_seconds",0));saveCoef(c);reference.setText("");}catch(Exception e){toast("Нужны эталон и полный стабильный сеанс на газу");}});
  sessionLitres=number(details,"Фактические литры за весь сеанс");
  button(details,"Калибровать по литрам").setOnClickListener(v->{try{checkSession(false);double l=value(sessionLitres);if(l<=0||l>1000)throw new IllegalArgumentException();saveCoef(l/num("stag_exposure",0));sessionLitres.setText("");}catch(Exception e){toast("Нужны литры за тот же полный сеанс без пропусков");}});
  button(details,"Сбросить калибровку").setOnClickListener(v->{prefs.edit().remove("gc_coef").apply();refresh();});
  label(details,"Расчёт бензина • приблизительно",22).setTextColor(0xffffc56a);
  label(details,"Расчёт по импульсам четырёх форсунок и оборотам, только в бензиновом режиме. Начальные допущения: 230 см³/мин при 3 бар, 0,005 мс/единицу импульса, задержка 0,8 мс, один впрыск за два оборота. Масштаб импульса и параметры конкретных форсунок требуют проверки. Довпрыск бензина на газе не измеряется. Коэффициент корректирует текущий и накопленный расход, настройки ЭБУ не меняет.",14);
  petrolFactor=number(details,"Коэффициент бензина (0,1–10)");
  petrolFactor.setText(String.format(Locale.ROOT,"%.3f",PetrolModel.multiplier(num("petrol_factor",1))));
  button(details,"Сохранить коэффициент бензина").setOnClickListener(v->{try{double k=value(petrolFactor);if(k<0.1||k>10)throw new IllegalArgumentException();prefs.edit().putLong("petrol_factor",Double.doubleToLongBits(k)).commit();refresh();toast("Коэффициент бензина сохранён");}catch(Exception e){toast("Введите число от 0,1 до 10");}});
  label(details,"Всего израсходовано топлива",22).setTextColor(GREEN);
  label(details,"Счётчики литров начинают учёт с версии 0.40, включают стоянку и не требуют GPS/OBD. Сохраняются после перезагрузки и не сбрасываются автоматически через 48 часов; ручной сброс среднего обнуляет оба счётчика. Используются текущие коэффициенты калибровки. Пропуски связи не оцениваются.",14);
  button(details,"Сбросить счётчики литров").setOnClickListener(v->new AlertDialog.Builder(this)
   .setMessage("Обнулить только общие счётчики литров газа и бензина? Средний расход и стоимость поездки сохранятся.")
   .setNegativeButton("Отмена",null).setPositiveButton("Сбросить",(d,w)->{
    if(StagMonitorService.resetFuelTotals(prefs))refresh();else toast("Не удалось сохранить сброс");
   }).show());
  label(details,"Фактический расход по заправкам",22).setTextColor(GREEN);
  km=number(details,"Пробег, км");litres=number(details,"Заправлено, л");
  button(details,"Подставить измеренный пробег").setOnClickListener(v->{double d=num("obd_m",0)/1000;if(d<=0||prefs.getLong("obd_gaps",0)>0){toast("Измеренный пробег неполный; введите показания одометра");return;}km.setText(String.format(Locale.ROOT,"%.3f",d));});
  button(details,"Сохранить заправку").setOnClickListener(v->saveFill());
  history=label(details,"",16);
  button(details,"Сбросить пробег и накопленный расход").setOnClickListener(v->{if(ObdMonitorService.active||StagMonitorService.active||prefs.getBoolean("resume_requested",false)){toast("Сначала отключите всё");return;}new AlertDialog.Builder(this).setMessage("Начать новый учёт пробега и расхода? Калибровка, адаптеры и история заправок сохранятся.").setNegativeButton("Отмена",null).setPositiveButton("Сбросить",(d,w)->{
   if(ObdMonitorService.active||StagMonitorService.active||prefs.getBoolean("resume_requested",false))return;
   android.content.SharedPreferences.Editor e=prefs.edit();
   for(String key:new String[]{"obd_m","obd_gaps","stag_exposure","stag_seconds","stag_gaps","stag_gas_seconds","stag_frames","trip_exposure","trip_metres","trip_seconds","trip_uncovered"})e.remove(key);
   e.commit();refresh();
  }).show();});
  button(details,"Очистить историю заправок").setOnClickListener(v->new AlertDialog.Builder(this).setMessage("Удалить историю заправок?").setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w)->{prefs.edit().remove("fills").apply();refresh();}).show());
  label(details,"Верхний ряд — газ, нижний — расчётный бензин. Слева мгновенные л/ч, посередине средние л/100 км, справа всего литров. Средние рассчитываются только по пробегу на соответствующем топливе (48 часов, включая стоянку). При смене топлива неактивный средний сохраняется без накопления. В трее средний последнего выбранного топлива; переключение при скорости выше 5 км/ч. Ручной сброс среднего очищает оба средних и оба счётчика литров.",14);
  refresh();
 }
 @Override protected void onStart(){super.onStart();visible=true;ui.removeCallbacks(refreshTask);ui.post(refreshTask);ClockGuardService.ensure(this);KloPrices.refresh(prefs);restoreRequested();}
 @Override protected void onStop(){visible=false;ui.removeCallbacks(refreshTask);if(obdPicker!=null){obdPicker.close();obdPicker=null;}super.onStop();}
 private void openGateway(boolean start){
  if(ObdMonitorService.active||StagMonitorService.active){toast("Сначала отключите всё");return;}
  pickerForStart=start;
  ArrayList<String> missing=new ArrayList<>();
  if(checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)missing.add(android.Manifest.permission.BLUETOOTH_CONNECT);
  if(checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED)missing.add(android.Manifest.permission.BLUETOOTH_SCAN);
  if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){missing.add(android.Manifest.permission.ACCESS_FINE_LOCATION);missing.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);}
  if(!missing.isEmpty()){requestPermissions(missing.toArray(new String[0]),52);return;}
  showGateway(start);
 }
 private void showGateway(boolean start){
  if(isFinishing()||isDestroyed())return;
  if(obdPicker!=null)obdPicker.close();
  obdPicker=new ObdPicker(this,prefs.getString("direct_mac",""),prefs.getString("direct_name",""),prefs.getString("direct_transport","BLE"),(address,name,transport)->{
   prefs.edit().putString("direct_mac",address).putString("direct_name",name).putString("direct_transport",transport).apply();refresh();
   if(start)confirm(1,address);else toast(address.isEmpty()?"Резерв OBD отключён":"Адаптер сохранён: "+name);
  });
  obdPicker.show();
 }
 private void configureBar(){
  LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);panel.setPadding(22,8,22,8);
  CheckBox enabled=new CheckBox(this);enabled.setText("Показывать расход в верхней панели");enabled.setChecked(prefs.getBoolean("bar_enabled",false));panel.addView(enabled);
  label(panel,"Зелёное пламя LPG — газ, синяя колонка — бензин. Средний переключается на активное топливо только при достоверной скорости выше 5 км/ч. На прогреве или при потере связи сохраняется предыдущий выбранный показатель; неактивный средний тусклее. Обновляется каждые 30 секунд достоверных данных, сброс через 48 часов. На газе л/ч отображаются после 3 минут подтверждённой стоянки, при движении сразу обратно. При потере связи — последнее среднее. До 100 м учтённого пробега или первого блока — прочерки.",15);
  SeekBar x=barSlider(panel,"Положение по горизонтали",850,prefs.getInt("bar_x",185),0);
  SeekBar y=barSlider(panel,"Высота (центр текста)",140,prefs.getInt("bar_y",38),10);
  SeekBar font=barSlider(panel,"Размер шрифта",53,prefs.getInt("bar_font",28),12);
  label(panel,"Надпись без фона и без перехвата касаний. Для отображения над системной строкой включите службу STAG — верхняя панель в специальных возможностях Android. Служба не читает экран. Без свежих данных отображаются прочерки.",14);
  Runnable save=()->prefs.edit().putBoolean("bar_enabled",enabled.isChecked()).putInt("bar_mode",0).putInt("bar_x",x.getProgress()).putInt("bar_y",y.getProgress()+10).putInt("bar_font",font.getProgress()+12).apply();
  ScrollView scroll=new ScrollView(this);scroll.addView(panel);
  new AlertDialog.Builder(this).setTitle("Верхняя панель").setView(scroll).setNegativeButton("Отмена",null)
   .setNeutralButton("Разрешение",(d,w)->{save.run();try{startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));}catch(Exception e){toast("Откройте специальные возможности в настройках Android");}})
   .setPositiveButton("Сохранить",(d,w)->{save.run();prefs.edit().remove("bar_preview_until").apply();if(enabled.isChecked()&&!FuelBarService.connected)toast("Включите службу STAG — верхняя панель в специальных возможностях");}).show();
 }
 private SeekBar barSlider(LinearLayout panel,String title,int max,int value,int min){
  label(panel,title,15);SeekBar bar=new SeekBar(this);bar.setMax(max);bar.setProgress(Math.max(0,Math.min(max,value-min)));panel.addView(bar);return bar;
 }
 private void choose(){
  if(StagMonitorService.active){toast("STAG уже работает; сначала отключите всё");return;}
  new AlertDialog.Builder(this).setTitle("Подключить").setItems(new String[]{"Автоматически: навигатор → GPS → Vgate","Только STAG (л/ч)"},(d,i)->{
   if(i==1){confirm(2,null);return;}
   if(ObdMonitorService.active){toast("Сначала отключите текущую запись скорости");return;}
   String saved=prefs.getString("direct_mac","");
   if(BluetoothAdapter.checkBluetoothAddress(saved)){
    String name=prefs.getString("direct_name","");
    new AlertDialog.Builder(this).setTitle("Резервный OBD").setMessage("Выбран: "+(name.isEmpty()?saved:name)+" ["+prefs.getString("direct_transport","BLE")+"]\nИспользуется только при устойчивом отсутствии скорости навигатора и GPS (проверка 5 с). Ноль км/ч — действительная скорость.").setNegativeButton("Отмена",null).setNeutralButton("Другой адаптер",(x,y)->openGateway(true)).setPositiveButton("Подключить",(x,y)->confirm(1,saved)).show();
   }else openGateway(true);
  }).show();
 }
 private void confirm(int mode,String mac){new AlertDialog.Builder(this).setTitle("Фоновый STAG").setMessage("Первое включение новой версии выполните на стоянке. Не запускайте параллельно диагностику STAG в Remote Agent. Чтение продолжится при сворачивании; при сне оно приостанавливается, после пробуждения восстанавливается. При обычной потере связи и занятом локальном сеансе повторные проверки продолжаются до отключения. При неподтверждённом завершении канала сохраняются защитные ограничения. Освобождение второго Bluetooth ещё не проверено на этой версии.").setNegativeButton("Отмена",null).setPositiveButton("Подключить",(d,w)->requestStart(mode,mac)).show();}
 private void requestStart(int mode,String mac){
  ArrayList<String> permissions=new ArrayList<>();
  if(checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)permissions.add("android.permission.POST_NOTIFICATIONS");
  if(mode!=2&&checkSelfPermission("android.permission.ACCESS_FINE_LOCATION")!=PackageManager.PERMISSION_GRANTED){permissions.add("android.permission.ACCESS_FINE_LOCATION");permissions.add("android.permission.ACCESS_COARSE_LOCATION");}
  if(mode==1&&mac!=null&&!mac.isEmpty()&&checkSelfPermission("android.permission.BLUETOOTH_CONNECT")!=PackageManager.PERMISSION_GRANTED)permissions.add("android.permission.BLUETOOTH_CONNECT");
  if(!permissions.isEmpty()){pendingMode=mode;pendingMac=mac;requestPermissions(permissions.toArray(new String[0]),51);return;}
  startMode(mode,mac);
 }
 @Override public void onRequestPermissionsResult(int request,String[] p,int[] results){super.onRequestPermissionsResult(request,p,results);if(request==52){showGateway(pickerForStart);return;}if(request!=51)return;int mode=pendingMode;String mac=pendingMac;pendingMode=-1;pendingMac=null;for(int r:results)if(r!=PackageManager.PERMISSION_GRANTED){toast("Часть источников недоступна: разрешения не предоставлены");break;}if(mode>=0&&visible)startMode(mode,mac);}
 private void restoreRequested(){
  if(!prefs.getBoolean("resume_requested",false))return;
  try{
   if(prefs.getBoolean("resume_speed",false)&&!ObdMonitorService.active)startForegroundService(new Intent(this,ObdMonitorService.class));
   if(!StagMonitorService.active)startForegroundService(new Intent(this,StagMonitorService.class).putExtra("restore",true));
  }catch(Exception e){toast("Восстановление: "+e.getClass().getSimpleName());}
 }
 private void startMode(int mode,String mac){
  prefs.edit().putInt("last_boot_count",BootStart.boot(this)).putBoolean("resume_requested",true).putBoolean("resume_speed",mode!=2).commit();
  try{if(mode!=2&&!ObdMonitorService.active){Intent i=new Intent(this,ObdMonitorService.class);if(mode==1)i.putExtra("direct_address",mac);startForegroundService(i);}
   startForegroundService(new Intent(this,StagMonitorService.class).putExtra("restore",true));status.setText("Подключение...");
  }catch(Exception e){toast("Не удалось запустить: "+e.getClass().getSimpleName());}
 }
 private void stopAll(){prefs.edit().putBoolean("resume_requested",false).putBoolean("resume_speed",false).putLong("stag_retry_at",0).commit();if(StagMonitorService.active)startService(new Intent(this,StagMonitorService.class).setAction(StagMonitorService.STOP));stopService(new Intent(this,ObdMonitorService.class));instant.setText("— л/ч");petrolInstant.setText("— л/ч");status.setText("Остановка соединений...");}
 private double num(String key,double def){return Double.longBitsToDouble(prefs.getLong(key,Double.doubleToLongBits(def)));}
 private double value(EditText e){double x=Double.parseDouble(e.getText().toString().trim().replace(',','.'));if(!Double.isFinite(x))throw new IllegalArgumentException();return x;}
 private String fmt(double x){return String.format(Locale.forLanguageTag("ru"),"%.2f",x);}
 private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
 private void checkSession(boolean gasOnly){double seconds=num("stag_seconds",0);if(StagMonitorService.active||seconds<10||num("stag_gaps",0)>1||num("stag_exposure",0)<=0||(gasOnly&&num("stag_gas_seconds",0)<seconds-0.001))throw new IllegalArgumentException();}
 private void saveCoef(double c){if(!(c>0)||!Double.isFinite(c))throw new IllegalArgumentException();prefs.edit().putLong("gc_coef",Double.doubleToLongBits(c)).apply();refresh();}
 private JSONArray fills(){try{return new JSONArray(prefs.getString("fills","[]"));}catch(Exception e){return new JSONArray();}}
 private void saveFill(){try{double k=value(km),l=value(litres);Decoder.average(l,k);if(k>100000||l>10000)throw new IllegalArgumentException();JSONArray a=fills();a.put(new JSONObject().put("km",k).put("l",l));prefs.edit().putString("fills",a.toString()).apply();km.setText("");litres.setText("");refresh();}catch(Exception e){toast("Проверьте пробег и литры");}}
 private void refresh(){
  if(clockSwitch!=null){boolean checked=ClockGuardService.enabled(prefs);if(clockSwitch.isChecked()!=checked)clockSwitch.setChecked(checked);clockStatus.setText(prefs.getString(ClockGuardService.STATUS,checked?"Ожидание проверки времени • требуется root":"Выключено"));}
  double saved=num("gc_coef",0);boolean calibrated=FuelModel.calibrated(saved);double c=FuelModel.effectiveCoefficient(saved);
  long now=SystemClock.elapsedRealtime(),age=now-prefs.getLong("stag_at",0),obdAge=now-prefs.getLong("obd_at",0);
  boolean stag=StagMonitorService.active,obd=ObdMonitorService.active;
  double speed=num("obd_speed",Double.NaN),flow=FuelModel.lph(c,num("gas_display_rate",Double.NaN));
  boolean fresh=prefs.getBoolean("resume_requested",false)&&stag&&age>=0&&age<=3000&&prefs.getLong("stag_at",0)>0;
  boolean speedFresh=obd&&prefs.getLong("obd_at",0)>0&&obdAge>=0&&obdAge<=3500&&Double.isFinite(speed)&&speed>=0&&speed<=180;
  instant.setText(OverlayText.hourly(fresh?flow:Double.NaN));
  double average,periodDistance,petrolDistance;
  synchronized(StagMonitorService.BAR_LOCK){
   average=StagMonitorService.savedAverage(prefs,c);
   periodDistance=BarAverage.current(System.currentTimeMillis(),prefs.getLong("bar_period_start",0))
    &&prefs.getInt("bar_calc_version",0)==BarAverage.VERSION?num("bar_distance",0):0;
   petrolDistance=BarAverage.current(System.currentTimeMillis(),prefs.getLong("petrol_period_start",0))
    &&prefs.getInt("petrol_calc_version",0)==BarAverage.PETROL_VERSION?num("petrol_distance",0):0;
  }
  int lastMode=prefs.getInt("last_fuel_mode",0);
  mean.setText(OverlayText.gasAccumulated(Double.NaN,Double.NaN,average,false,lastMode,fresh));
  double petrolK=PetrolModel.multiplier(num("petrol_factor",1));
  petrolInstant.setText(OverlayText.hourly(fresh?num("petrol_live_lph",Double.NaN)*petrolK:Double.NaN));
  petrolMean.setText(OverlayText.average(StagMonitorService.savedPetrolAverage(prefs,petrolK)));
  synchronized(StagMonitorService.BAR_LOCK){
   gasTotal.setText(fmt(FuelTotals.gasLitres(num("fuel_total_gas",0),c))+" л");
   petrolTotal.setText(fmt(FuelTotals.petrolLitres(num("fuel_total_petrol",0),petrolK))+" л");
   boolean running=prefs.getBoolean("journey_running",false);
   boolean partial=prefs.getBoolean("journey_partial",false);
   journeyLabel.setText((running?"Текущая поездка: ":"Последняя поездка: ")+TripCost.display(StagMonitorService.savedJourneyCost(prefs))+
    (partial?" • неполные данные":""));
  }
  priceLabel.setText(KloPrices.description(prefs)+" • цены фиксируются на начало поездки");
  double distance=num("trip_metres",0),exposure=num("trip_exposure",0),uncovered=num("trip_uncovered",0);
  double tripMean=distance>=100?100000*exposure*c/distance:Double.NaN;
  JSONArray a=fills();double k=0,l=0;StringBuilder h=new StringBuilder("История заправок\n");
  for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o==null)continue;double x=o.optDouble("km"),y=o.optDouble("l");if(!Double.isFinite(x)||!Double.isFinite(y)||x<=0||y<0)continue;k+=x;l+=y;if(i>=a.length()-10)h.append(fmt(x)).append(" км / ").append(fmt(y)).append(" л = ").append(fmt(Decoder.average(y,x))).append(" л/100 км\n");}
  String meanLabel=lastMode==1?"Бензин • учёт газа приостановлен":Double.isFinite(average)
   ?(fresh&&speedFresh?"Средний за текущий период":"Последний средний за текущий период")
   :"Средний: ожидаем достоверный пробег";
  String ss=prefs.getString("stag_state","STAG выключен");
  long retryAt=prefs.getLong("stag_retry_at",0);
  if(stag&&prefs.getBoolean("resume_requested",false)&&retryAt>0){
   long left=ResumePolicy.remainingSeconds(retryAt,now);
   ss+=left>0?" • повтор через "+left+" с":" • начинаю проверку…";
  }
  if(stag&&!fresh&&prefs.getLong("stag_at",0)>0)ss+=" • данные устарели";
  String os=obd?prefs.getString("obd_state","OBD подключение"):"OBD выключен";
  status.setText(ss+"\n"+os+(speedFresh?" • "+fmt(speed)+" км/ч":"")+"\n"+meanLabel+" • газ "+fmt(periodDistance/1000)+" км / бензин "+fmt(petrolDistance/1000)+" км");
  telemetry.setText("OBD: "+prefs.getString("elm_detail","ещё нет ответов ELM327")+"\n"+prefs.getString("stag_latest","Нет кадров")+"\nКадров: "+prefs.getInt("stag_frames",0)+" • учтено STAG: "+fmt(num("stag_seconds",0))+" с\nПропуски STAG: "+fmt(num("stag_gaps",0))+" с • неполное покрытие скорости: "+fmt(uncovered)+" с\nСредний за полный сеанс: "+(Double.isFinite(tripMean)?fmt(tripMean)+" л/100 км":"—")+"\nПробег GPS/навигатор/OBD: "+String.format(Locale.forLanguageTag("ru"),"%.3f",num("obd_m",0)/1000)+" км");
  calStatus.setText(calibrated?"Коэффициент сохранён • расчётные литры за сеанс: "+fmt(c*num("stag_exposure",0)):"Штатная формула STAG, параметры 0x7C из журнала от 05.12.2026. Дополнительная калибровка не задана.");
  if(k>0)h.append("Средний по заправкам: ").append(fmt(Decoder.average(l,k))).append(" л/100 км");
  history.setText(h.toString());
  if(gatewayLabel!=null){String address=prefs.getString("direct_mac",""),name=prefs.getString("direct_name","");gatewayLabel.setText("Резерв OBD: "+(address.isEmpty()?"не выбран":(name.isEmpty()?address:name+" • "+address)+" ["+prefs.getString("direct_transport","BLE")+"]"));}
 }
 private boolean exportingJournal;
 private void exportJournal(boolean share){
  if(exportingJournal){toast("Журнал уже сохраняется");return;}
  if(!getFileStreamPath(StagMonitorService.JOURNAL).exists()){toast("Нет журнала");return;}
  exportingJournal=true;
  new Thread(()->{
   try{
    JournalExport.Saved saved=JournalExport.save(this,StagMonitorService.JOURNAL);
    runOnUiThread(()->{
     exportingJournal=false;
     if(isFinishing()||isDestroyed())return;
     toast("Сохранено: Download/"+saved.name);
     if(share){
      Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain")
       .putExtra(Intent.EXTRA_STREAM,saved.uri)
       .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      send.setClipData(ClipData.newUri(getContentResolver(),saved.name,saved.uri));
      try{startActivity(Intent.createChooser(send,"Отправить журнал STAG"));}
      catch(ActivityNotFoundException e){toast("Файл сохранён в Download; отправь его вручную");}
     }
    });
   }catch(Exception e){runOnUiThread(()->{exportingJournal=false;
    if(!isFinishing()&&!isDestroyed())toast("Не удалось сохранить журнал: "+e.getMessage());});}
  },"STAG-journal-export").start();
 }
}
