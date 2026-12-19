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

public final class MainActivity extends Activity {
 private android.content.SharedPreferences prefs;
 private LinearLayout root,details;
 private TextView mean,instant,gasTotal,petrolMean,petrolInstant,petrolTotal,status,journeyLabel,priceLabel,telemetry,calStatus;
 private EditText km,litres;
 private Button connect,stop;
 private boolean visible;
 private FuelDiagnostic fuelDiagnostic;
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
  label(root,"STAG LPG Monitor • 0.52",26).setTextColor(GREEN);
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
  label(details,"Бензин: MD319791 • 230 см³/мин при 3 бар • номинальная поправка давления +5,4% (оценка)",14);
  button(details,"Диагностика расхода бензина (OBD + MUT)").setOnClickListener(v->startFuelDiagnostic());
  button(details,"Поиск заводского расхода (MUT-II)").setOnClickListener(v->chooseFactoryFuelSearch());
  button(details,"Настройка и адаптация РХХ (MUT-II)").setOnClickListener(v->showIscMenu());
  label(details,"Калибровка по заправке",22).setTextColor(GREEN);
  label(details,"Заправь газ до полного, сбрось средний расход синей кнопкой. При следующей заправке до полного введи пробег только на газу и количество заправленных литров. Желательно проехать не менее 100 км. Не сбрасывай счётчики перед калибровкой.",15);
  km=number(details,"Пробег на газу, км");
  litres=number(details,"Заправлено газа, л");
  calStatus=label(details,"",16);
  button(details,"Рассчитать и калибровать расход газа").setOnClickListener(v->calibrateFill());
  refresh();
 }
 @Override protected void onStart(){super.onStart();visible=true;ui.removeCallbacks(refreshTask);ui.post(refreshTask);ClockGuardService.ensure(this);KloPrices.refresh(prefs);restoreRequested();if(fuelDiagnostic==null&&prefs.getBoolean(IscActuatorPlan.RELEASE_REQUIRED,false))showIscRecovery();}
 @Override protected void onStop(){if(fuelDiagnostic!=null)fuelDiagnostic.cancel();visible=false;ui.removeCallbacks(refreshTask);if(obdPicker!=null){obdPicker.close();obdPicker=null;}super.onStop();}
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
 private void calibrateFill(){
  final double k,l,reference,current;
  final long generation;
  final FillCalibration.Result r;
  try{
   k=value(km);l=value(litres);
   synchronized(StagMonitorService.BAR_LOCK){
    generation=prefs.getLong("fuel_totals_generation",0);
    reference=num("fuel_total_gas",0);
    current=FuelModel.effectiveCoefficient(num("gc_coef",0));
    r=FillCalibration.calculate(k,l,reference,current);
   }
  }catch(IllegalArgumentException ex){
   toast(ex.getMessage()==null?"Введите пробег и литры за один период":ex.getMessage());return;
  }
  String message="Фактический расход: "+fmt(r.actualMean)+" л/100 км\n"
   +"Расчётный за тот же пробег: "+fmt(r.estimatedMean)+" л/100 км\n"
   +"Заправлено: "+fmt(l)+" л; учтено программой: "+fmt(r.estimatedLitres)+" л\n"
   +"Поправка к текущей калибровке: ×"+String.format(Locale.ROOT,"%.3f",r.multiplier)+"\n\n"
   +"Подтверди, что счётчики были сброшены после предыдущей полной заправки, а STAG учитывал газ за весь этот пробег. Пропуски связи могут исказить калибровку. Настройки газового блока и ранее начисленная стоимость поездок не изменятся.";
  new AlertDialog.Builder(this).setTitle("Калибровка газа").setMessage(message)
   .setNegativeButton("Отмена",null).setPositiveButton("Применить",(d,w)->{
    synchronized(StagMonitorService.BAR_LOCK){
     if(prefs.getLong("fuel_totals_generation",0)!=generation ||
        Math.abs(num("fuel_total_gas",0)-reference)>0.01 ||
        FuelModel.effectiveCoefficient(num("gc_coef",0))!=current){
      toast("Счётчик изменился. Повтори расчёт на стоянке.");return;
     }
     if(!prefs.edit().putLong("gc_coef",Double.doubleToLongBits(r.coefficient))
       .putLong("fill_cal_km",Double.doubleToLongBits(k))
       .putLong("fill_cal_litres",Double.doubleToLongBits(l))
       .putLong("fill_cal_factor",Double.doubleToLongBits(r.multiplier)).commit()){
      toast("Не удалось сохранить калибровку");return;
     }
    }
    km.setText("");litres.setText("");refresh();
    toast("Калибровка газа сохранена");
   }).show();
 }
 private void refresh(){
  if(clockSwitch!=null){boolean checked=ClockGuardService.enabled(prefs);if(clockSwitch.isChecked()!=checked)clockSwitch.setChecked(checked);clockStatus.setText(prefs.getString(ClockGuardService.STATUS,checked?"Ожидание проверки времени • требуется root":"Выключено"));}
  double c=FuelModel.effectiveCoefficient(num("gc_coef",0));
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
  double petrolK=PetrolModel.configuredMultiplier(num("petrol_factor",1));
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
  double lastKm=num("fill_cal_km",0),lastLitres=num("fill_cal_litres",0);
  String last=lastKm>0&&lastLitres>0?"\nПоследняя калибровка: "+fmt(100*lastLitres/lastKm)+" л/100 км ("+fmt(lastKm)+" км / "+fmt(lastLitres)+" л)":"";
  calStatus.setText("Учтено газа после сброса: "+fmt(FuelTotals.gasLitres(num("fuel_total_gas",0),c))+" л"
   +"\nКоэффициент к штатному: ×"+String.format(Locale.ROOT,"%.3f",c/FuelModel.DEFAULT_COEFFICIENT)+last);
  if(gatewayLabel!=null){String address=prefs.getString("direct_mac",""),name=prefs.getString("direct_name","");gatewayLabel.setText("Резерв OBD: "+(address.isEmpty()?"не выбран":(name.isEmpty()?address:name+" • "+address)+" ["+prefs.getString("direct_transport","BLE")+"]"));}
 }
 private void showIscMenu(){
  if(fuelDiagnostic!=null){toast("Диагностика уже выполняется");return;}
  final String[] options={"Сервисный режим РХХ (SAS) • тест №30","Проверка положения • зажигание включено (30 с)","Проверка прогретого ХХ (2 мин)","Обучение ХХ после сброса (10 мин)","Проверка реакции на нагрузку (1,5 мин)","Пошаговая инструкция • регулировка и адаптация"};
  new AlertDialog.Builder(this).setTitle("Настройка РХХ • Space Star 4G18")
   .setItems(options,(d,i)->{
    if(i==5){showIscGuide();return;}
    String[] modes={IscActuatorPlan.MODE,IscDiagnosticPlan.KEY,IscDiagnosticPlan.IDLE,IscDiagnosticPlan.LEARN,IscDiagnosticPlan.LOAD};
    startFuelDiagnostic(modes[i]);
   }).setNegativeButton("Закрыть",null).show();
 }
 private boolean isIscMode(String mode){return IscActuatorPlan.MODE.equals(mode)||IscDiagnosticPlan.supports(mode);}
 private void showIscRecovery(){
  new AlertDialog.Builder(this).setTitle("Внимание: выход из режима SAS не подтверждён")
   .setMessage("Прежний сеанс мог оставить РХХ зафиксированным. Не трогай регулировочный винт и не продолжай движение. Заглуши двигатель, полностью выключи зажигание и дождись отключения ЭБУ. Только после этого подтверди, что двигатель и зажигание были выключены. При сомнениях оставь предупреждение.")
   .setNegativeButton("Пока не выключал",null).setPositiveButton("Двигатель и зажигание выключены",(d,w)->{
    if(prefs.edit().putBoolean(IscActuatorPlan.RELEASE_REQUIRED,false).commit())toast("Подтверждение выключения записано");else toast("Не удалось сохранить подтверждение");
   }).show();
 }
 private void showIscGuide(){
  new AlertDialog.Builder(this).setTitle("Регулировка базового холостого хода (SAS)")
   .setMessage("Space Star 4G18 MPI, MR578041. Руководство Mitsubishi: разделы 00-19, 13B-78, 11B-11. Базовые обороты в тесте №30: 750 ± 50 об/мин. После выхода обычный ХХ: 750 ± 100.\n\n"
    +"1. Сначала убедись, что РХХ, свечи, форсунки, компрессия, дроссель и отсутствие подсоса воздуха в порядке. Заводской SAS не нужно трогать без причины.\n\n"
    +"2. На открытом воздухе прогрей двигатель до 80–90 °C. Селектор строго P, ручник, машина неподвижна, бензин. Выключи A/C, печку, фары, обогревы и другие нагрузки; дождись естественной остановки вентилятора охлаждения, НЕ отключай его. Закрой другие OBD-программы, оставь STAG подключённым.\n\n"
    +"3. Запусти «Сервисный режим РХХ (SAS)». Программа проверяет ID ЭБУ и условия, отправляет A0C3 только после проверки. Дождись надписи «ФИКСАЦИЯ ПОДТВЕРЖДЕНА» (флаг A022 0x04 и текущие/целевые шаги совпали). Если связи нет или режим не подтверждён, винт не трогай.\n\n"
    +"4. Смотри точные обороты OBD. Если они 700–800, ничего не регулируй. При необходимости подстрой только воздушный винт SAS (байпас), НЕ заводской упор заслонки Fixed SAS и не датчик TPS. Не нажимай газ. Если двигатель глохнет, обороты резко растут или включился вентилятор — останови тест; если опасно, сразу выключи зажигание.\n\n"
    +"5. Нажми «Завершить / освободить РХХ»; максимум 120 сек, затем автоотмена. Программа отправляет A0F3 и проверяет исчезновение флага. Если освобождение не подтверждено — заглуши двигатель, выключи зажигание, не езди.\n\n"
    +"6. После подтверждения выхода выключи зажигание, затем запусти и прогрей мотор на бензине. Оставь на ХХ без нагрузки около 10 минут (пункт «Обучение ХХ»). Если аккумулятор уже отключался при ремонте, после прогрева также выполни 10 минут ХХ на бензине, P, без нагрузки. Специально отключать питание для регулировки не нужно. Приложение считает время и наблюдает параметры, а обучение выполняет сам ЭБУ. После этого проверь ХХ и реакцию на нагрузку.\n\n"
    +"Принудительная команда и отмена найдены в ROM 88460011, совместимость твоего Vgate/старой ROM проверяется на автомобиле. Первый сеанс — только проверка без вращения винта: сохрани журнал. F3 освобождает исполнительные тесты, не является сбросом адаптаций РХХ.")
   .setPositiveButton("Понятно",(d,w)->showIscMenu()).setNegativeButton("Закрыть",null).show();
 }
 private void chooseFactoryFuelSearch(){
  if(fuelDiagnostic!=null){toast("Диагностика уже выполняется");return;}
  final String[] modes={FuelDiagnosticPlan.MCD,FuelDiagnosticPlan.PETROL_CANDIDATES,FuelDiagnosticPlan.ENGINE_OFF,FuelDiagnosticPlan.PETROL_IDLE,FuelDiagnosticPlan.PETROL_LOAD};
  new AlertDialog.Builder(this).setTitle("Поиск параметра расхода ЭБУ")
   .setItems(new String[]{"MCD: заводские пакеты расхода (новый тест)","Короткий тест кандидатов (по журналам 0.54)","Полный: зажигание включено, двигатель заглушен","Полный: прогретый двигатель, бензин, холостой ход","Полный: бензин, холостой ход с дополнительной нагрузкой"},(d,i)->startFuelDiagnostic(modes[i]))
   .setNegativeButton("Отмена",null).show();
 }
 private void startFuelDiagnostic(){startFuelDiagnostic(null);}
 private void startFuelDiagnostic(String searchMode){
  if(fuelDiagnostic!=null){toast("Диагностика уже выполняется");return;}
  if(IscActuatorPlan.MODE.equals(searchMode)&&prefs.getBoolean(IscActuatorPlan.RELEASE_REQUIRED,false)){showIscRecovery();return;}
  String mac=prefs.getString("direct_mac","");
  if(mac.isEmpty()){toast("Сначала выбери Vgate в настройках");return;}
  if(checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){
   requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_CONNECT},53);
   toast("Разреши Bluetooth и повтори диагностику");return;
  }
  String message;
  if(searchMode==null)message="На стоянке, селектор P/N, ручник. Закрой навигатор полностью и другие OBD-программы. Двигатель прогрет, переключён на бензин; STAG оставь подключённым. Проверка OBD-II и расширенного MUT-II A0 только читает данные. Сначала оставь двигатель на холостом ходу; если проверка дойдёт до MUT-II A0, можно ненадолго плавно поднять обороты до 1500–2000 и снова отпустить педаль. Расход и коэффициенты не изменяются. Результат сохраняется в Download автоматически.";
  else if(IscActuatorPlan.MODE.equals(searchMode)){
   message="ТЕСТ №30 — только на открытом воздухе. Селектор P, ручник; двигатель на БЕНЗИНЕ, ОЖ 80–90 °C. Не трогай газ. Кондиционер, свет, обогревы и печка выключены. Дождись естественной остановки вентилятора охлаждения, не отключай его. STAG подключён; навигатор и другие программы OBD закрыты.\n\n"
    +"Начнётся проверка ID и условий, затем A0C3 (фиксация). Первый сеанс — только наблюдение, винт не трогай, сохрани журнал. После проверки совместимости регулируй только воздушный SAS при подтверждённой фиксации; 750±50 об/мин. Не трогай винт если норма. Не начинай движение и не оставляй машину. Выход A0F3 по кнопке или через 120 секунд. Если связь потеряна/выход не подтверждён — немедленно заглуши двигатель и полностью выключи зажигание. Согласен, что все условия соблюдены?";
  }
  else if(IscDiagnosticPlan.supports(searchMode)){
   String action=IscDiagnosticPlan.KEY.equals(searchMode)?"Включи зажигание, двигатель НЕ запускай.":IscDiagnosticPlan.LEARN.equals(searchMode)?"После выполненного при необходимости сброса адаптаций прогрей мотор. 10 минут не нажимай газ.":IscDiagnosticPlan.LOAD.equals(searchMode)?"Прогрей мотор; сначала выключи дополнительную нагрузку. Включи и выключи её по подсказкам.":"Прогрей мотор до 80–95 °C; не нажимай газ.";
   message="На открытом воздухе, автомобиль неподвижен, P, ручник. Закрой навигатор и другие OBD-программы. "+action+" Для работающего двигателя: только бензин, без нагрузки (кроме теста нагрузки). Сохранится журнал MUT. Только чтение; приложение не сбрасывает адаптации и не управляет РХХ.";
  }
  else if(FuelDiagnosticPlan.MCD.equals(searchMode))message="На открытом воздухе: автомобиль неподвижен, селектор P, ручник. Прогрей двигатель и переключи на бензин. Закрой навигатор и другие OBD-программы; STAG оставь включённым. Не нажимай газ. Тест попробует открыть заводское соединение по адресу 0x10 и 20 секунд принимать пакеты. Никаких записей в ЭБУ или изменений калибровки. Даже если адаптер не поддерживает режим, журнал сохранится в Download.";
  else if(FuelDiagnosticPlan.PETROL_CANDIDATES.equals(searchMode))message="На открытом воздухе, остановись, селектор P, ручник. Двигатель прогрет, работает на бензине на холостом ходу. Закрой навигатор и другие OBD-программы; STAG оставь подключённым. Сначала выключи кондиционер и дополнительную нагрузку. Следи за подсказками: включи кондиционер (или обогрев заднего стекла), когда проверка попросит, затем выключи. Не нажимай газ. 6 коротких проходов, только чтение. Журнал сохранится в Download.";
  else {
   String mode=FuelDiagnosticPlan.ENGINE_OFF.equals(searchMode)?"Включи зажигание, НЕ запускай двигатель.":FuelDiagnosticPlan.PETROL_IDLE.equals(searchMode)?"Прогретый двигатель работает на бензине на холостом ходу. Не нажимай газ.":"Прогретый двигатель на бензине, холостой ход. Включи кондиционер (если доступен) или обогрев заднего стекла; не нажимай газ.";
   message="На открытом воздухе, автомобиль неподвижен, селектор P, ручник. Закрой навигатор полностью и другие OBD-программы. "+mode+" Оставь STAG включённым. Не меняй режим до конца проверки (обычно несколько минут). Два прохода по 191 адресу MUT A0; только чтение. Результат сохраняется в Download, даже если остановить проверку. Расход не меняется.";
  }
  new AlertDialog.Builder(this).setTitle(isIscMode(searchMode)?"Калибровка РХХ":searchMode==null?"Диагностика бензина":"Поиск заводского расхода")
   .setMessage(message)
   .setNegativeButton("Отмена",null).setPositiveButton("Начать",(d,w)->{
    if(!ObdMonitorService.reserveDiagnostic()){toast("Vgate уже зарезервирован диагностикой");return;}
    ProgressDialog progress=new ProgressDialog(this);progress.setTitle(isIscMode(searchMode)?"РХХ — MUT-II":searchMode==null?"OBD-II + Mitsubishi MUT":"Поиск расхода ЭБУ — MUT");
    progress.setMessage("Подготовка Vgate");progress.setIndeterminate(true);
    progress.setCancelable(false);
    progress.setButton(DialogInterface.BUTTON_NEGATIVE,IscActuatorPlan.MODE.equals(searchMode)?"Завершить / освободить РХХ":"Остановить",(DialogInterface.OnClickListener)null);
    fuelDiagnostic=new FuelDiagnostic(this,mac,prefs.getString("direct_transport","BLE"),searchMode,
      state->runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()&&progress.isShowing())progress.setMessage(state);}),
      (saved,error,summary)->runOnUiThread(()->{
       fuelDiagnostic=null;if(progress.isShowing())progress.dismiss();
       if(isFinishing()||isDestroyed())return;
       if(saved==null){
        if(IscActuatorPlan.MODE.equals(searchMode)&&prefs.getBoolean(IscActuatorPlan.RELEASE_REQUIRED,false))showIscRecovery();
        else toast(error);return;
       }
       new AlertDialog.Builder(this).setTitle("Журнал диагностики")
        .setMessage((error.isEmpty()?"Проверка завершена":error)+(summary.isEmpty()?"":"\n\n"+summary)+"\nDownload/"+saved.name)
        .setNegativeButton("Закрыть",null).setPositiveButton("Поделиться",(x,y)->{
         Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM,saved.uri)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
         send.setClipData(ClipData.newUri(getContentResolver(),saved.name,saved.uri));
         try{startActivity(Intent.createChooser(send,"Отправить диагностику"));}catch(Exception ex){toast("Файл в Download");}
        }).show();
      }));
    progress.show();
    progress.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener(v->{
     if(fuelDiagnostic!=null){fuelDiagnostic.cancel();v.setEnabled(false);progress.setMessage(IscActuatorPlan.MODE.equals(searchMode)?"Освобождение РХХ — дождись подтверждения":"Остановка…");}
    });
    if(progress.getWindow()!=null)progress.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);fuelDiagnostic.start();
   }).show();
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
