package ua.stag.lpgmonitor;
import android.app.Activity;
import android.os.Bundle;
import android.content.*;
import android.graphics.Color;
import android.widget.*;
import android.view.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

public final class MainActivity extends Activity {
 private TextView readings,average,history,liveAge,estimated,obdStatus,dashAvg,dashInstant,dashStatus;
 private LinearLayout details;
 private final Runnable obdUi=new Runnable(){public void run(){renderObd();if(visible)uiHandler.postDelayed(this,1000);}};
 private EditText reference;
 private FuelModel.Total lastTotal;
 private FuelModel.Accumulator liveModel;
 private double coefficient;
 private static final String JOURNAL="last-stag.txt";
 private long lastFrameMs;
 private java.util.Set<String> usbBefore;
 private boolean usbLost;
 private java.util.Set<String> usbDevices(){try{android.hardware.usb.UsbManager m=getSystemService(android.hardware.usb.UsbManager.class);if(m==null)return null;java.util.Set<String> result=new java.util.HashSet<>();for(android.hardware.usb.UsbDevice d:m.getDeviceList().values())result.add(d.getDeviceName()+":"+d.getVendorId()+":"+d.getProductId());return result;}catch(Exception e){return null;}}
 private int liveFrames;
 private final android.os.Handler uiHandler=new android.os.Handler(android.os.Looper.getMainLooper());
 private final Runnable ticker=new Runnable(){public void run(){if(liveThread!=null&&visible){java.util.Set<String> nowUsb=usbDevices();if(!cancelled&&usbBefore!=null&&(nowUsb==null||!nowUsb.containsAll(usbBefore))){usbLost=true;cancelRead();liveAge.setText("USB-устройство исчезло • чтение остановлено");return;}if(liveFrames>=40){if(dashInstant!=null)dashInstant.setText("— л/ч");liveAge.setText("Все пакеты получены • завершение соединения");}else if(lastFrameMs>0){long age=android.os.SystemClock.elapsedRealtime()-lastFrameMs;if(age>3000&&dashInstant!=null)dashInstant.setText("— л/ч");liveAge.setText("Возраст последнего пакета: "+(age/1000)+" с"+(age>3000?" • данные устарели":""));}uiHandler.postDelayed(this,1000);}}};
 private Button liveButton;
 private volatile boolean visible, cancelled;
 private volatile java.lang.Process liveProcess;
 private volatile Thread liveThread;
 private EditText km,litres;
 private android.content.SharedPreferences prefs;
 private LinearLayout root;
 private final int GREEN=0xff6be39c;
 private TextView label(String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(0,8,0,8);root.addView(t);return t;}
 private Button button(String s){Button b=new Button(this);b.setText(s);root.addView(b);return b;}
 private EditText number(String hint){EditText e=new EditText(this);e.setHint(hint);e.setInputType(8194);e.setSingleLine(true);root.addView(e);return e;}
 @Override public void onCreate(Bundle b){super.onCreate(b);prefs=getSharedPreferences("lpg",0);
  ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(0xff12181c);root.setPadding(28,16,28,28);scroll.addView(root);setContentView(scroll);
  label("STAG LPG Monitor • 0.7",27).setTextColor(GREEN);
  LinearLayout dashboard=new LinearLayout(this);dashboard.setOrientation(0);root.addView(dashboard);
  dashAvg=tile(dashboard,"СРЕДНИЙ • ПО ЗАПРАВКАМ","— л/100 км");
  dashInstant=tile(dashboard,"МГНОВЕННЫЙ • STAG","— л/ч");
  dashStatus=label("Соединения расходомера выключены",16);
  LinearLayout actions=new LinearLayout(this);actions.setOrientation(0);root.addView(actions);
  Button start=new Button(this);start.setText("Подключить");actions.addView(start,new LinearLayout.LayoutParams(0,-2,1));start.setOnClickListener(v->connectionDialog());
  Button stop=new Button(this);stop.setText("Отключить всё");actions.addView(stop,new LinearLayout.LayoutParams(0,-2,1));stop.setOnClickListener(v->{cancelRead();stopService(new Intent(this,ObdMonitorService.class));dashInstant.setText("— л/ч");dashStatus.setText("Остановка соединений расходомера");});
  button("Калибровка и настройки").setOnClickListener(v->{details.setVisibility(details.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);});
  details=new LinearLayout(this);details.setOrientation(1);details.setVisibility(View.GONE);root.addView(details);root=details;
  label("Barracuda 120 • STAG: тест на стоянке с контролем USB; пробег OBD: фоновый мониторинг.",16);
  readings=label("Нет импортированных показаний",22);
  liveAge=label("Нет активной телеметрии",16);
  coefficient=Double.longBitsToDouble(prefs.getLong("coef",Double.doubleToLongBits(0)));
  estimated=label("Расчётный расход: требуется калибровка",24);estimated.setTextColor(GREEN);
  try{lastTotal=FuelModel.fromLog(load(openFileInput(JOURNAL)));showEstimate(lastTotal,Double.NaN);}catch(IOException ignored){}
  liveButton=button("Читать STAG на стоянке");liveButton.setOnClickListener(v->{if(liveThread!=null){cancelRead();return;}new android.app.AlertDialog.Builder(this).setTitle("Тест только на стоянке").setMessage("Автомобиль припаркован на открытом воздухе, двигатель работает, Remote Agent не выполняет тест STAG. Разрешаю один цикл до 40 пакетов (не более 75 секунд). Не начинать движение до завершения.").setNegativeButton("Отмена",null).setPositiveButton("Начать",(d,w)->startRead()).show();});
  button("Импортировать журнал STAG (.txt)").setOnClickListener(v->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("text/*").addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,1);});
  button("Открыть архив реальных тестов").setOnClickListener(v->{try{showReport(load(getAssets().open("sample.txt")),"Архив, не текущие данные");}catch(Exception e){error(e);}});
  button("Сохранить последний журнал в файл").setOnClickListener(v->{if(liveThread!=null){Toast.makeText(this,"Дождитесь завершения чтения",0).show();return;}if(!getFileStreamPath(JOURNAL).exists()){Toast.makeText(this,"Нет записанного журнала",0).show();return;}Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"STAG-telemetry.txt");startActivityForResult(i,2);});
  label("Калибровка расчётной модели",22).setTextColor(GREEN);
  label("Если известен независимый средний расход в л/ч за последний стабильный сеанс на газу, введите его. Без эталона литры не вычисляются. Эта модель предварительная, давление и температура пока не расшифрованы.",15);
  reference=number("Эталонный расход за сеанс, л/ч");
  button("Калибровать по эталону").setOnClickListener(v->{try{if(liveThread!=null||lastTotal==null||lastTotal.seconds<10||lastTotal.gapSeconds>1||lastTotal.gasSeconds<lastTotal.seconds-0.001)throw new IllegalArgumentException();coefficient=FuelModel.calibrate(value(reference),lastTotal.meanRate());prefs.edit().putLong("coef",Double.doubleToLongBits(coefficient)).apply();showEstimate(lastTotal,Double.NaN);reference.setText("");}catch(Exception e){error(e);}});
  button("Сбросить калибровку").setOnClickListener(v->{coefficient=0;prefs.edit().remove("coef").apply();showEstimate(lastTotal,Double.NaN);});
  label("Пробег OBD навигатора",22).setTextColor(GREEN);
  obdStatus=label("Запись выключена",22);
  button("Выбрать источник OBD").setOnClickListener(v->connectionDialog());
  button("Остановить запись пробега").setOnClickListener(v->{stopService(new Intent(this,ObdMonitorService.class));renderObd();});
  button("Сбросить записанный пробег").setOnClickListener(v->{if(ObdMonitorService.active){Toast.makeText(this,"Сначала остановите запись",0).show();return;}new android.app.AlertDialog.Builder(this).setMessage("Сбросить пробег OBD и отметки пропусков?").setNegativeButton("Отмена",null).setPositiveButton("Сбросить",(d,w)->{prefs.edit().remove("obd_m").remove("obd_gaps").apply();renderObd();}).show();});
  label("Расход по фактической заправке (средний на главном экране)",22).setTextColor(GREEN);
  label("Введите пробег и объём газа между заправками до одинакового уровня. Если часть пути на бензине, учитывайте это при оценке.",15);
  km=number("Пробег, км");litres=number("Заправлено, л");
  button("Подставить записанный пробег OBD").setOnClickListener(v->{double d=Double.longBitsToDouble(prefs.getLong("obd_m",0))/1000;if(d<=0||prefs.getLong("obd_gaps",0)>0){Toast.makeText(this,"Нет полного пробега без пропусков; введите пробег одометра",1).show();return;}km.setText(String.format(Locale.ROOT,"%.3f",d));});
  average=label("— л/100 км",32);average.setTextColor(GREEN);
  button("Рассчитать и сохранить").setOnClickListener(v->saveFill());
  history=label("",16);refresh();
  button("Очистить историю").setOnClickListener(v->new android.app.AlertDialog.Builder(this).setMessage("Удалить записи заправок?").setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w)->{prefs.edit().remove("fills").apply();refresh();}).show());
  label("Расчёт по модели относится только к записанным интервалам. Счётчики STAG не считаются литрами. Для среднего расхода используйте заправки и полный пробег. Фоновой записи газа пока нет.",14);
  String last=prefs.getString("last","");if(!last.isEmpty())readings.setText(last);
 }
 @Override protected void onStart(){super.onStart();visible=true;uiHandler.removeCallbacks(obdUi);uiHandler.post(obdUi);}
 @Override protected void onStop(){visible=false;uiHandler.removeCallbacks(obdUi);cancelRead();super.onStop();}
 private TextView tile(LinearLayout parent,String heading,String initial){LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);panel.setGravity(Gravity.CENTER);panel.setPadding(14,24,14,24);android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(0xff1f2b33);bg.setCornerRadius(18);panel.setBackground(bg);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(6,6,6,6);parent.addView(panel,lp);TextView title=new TextView(this);title.setText(heading);title.setTextSize(18);title.setGravity(Gravity.CENTER);panel.addView(title);TextView value=new TextView(this);value.setText(initial);value.setTextSize(44);value.setTextColor(GREEN);value.setGravity(Gravity.CENTER);panel.addView(value);return value;}
 private void connectionDialog(){new android.app.AlertDialog.Builder(this).setTitle("Подключение").setItems(new String[]{"Навигатор (не занимает Bluetooth)","Самостоятельно Vgate BLE (навигатор остановлен)","STAG — локальное чтение на стоянке"},(d,i)->{if(i==2){if(liveThread==null)liveButton.performClick();return;}if(ObdMonitorService.active){Toast.makeText(this,"Сначала отключите запись OBD",0).show();return;}if(i==0)beginObd(null);else{EditText mac=new EditText(this);mac.setSingleLine(true);mac.setHint("AA:BB:CC:DD:EE:FF");mac.setText(prefs.getString("direct_mac",""));new android.app.AlertDialog.Builder(this).setTitle("Vgate iCar Pro 2S").setMessage("Остановите навигатор и другие приложения OBD. Введите BLE MAC именно своего адаптера. Режим экспериментальный, первая проверка только на стоянке.").setView(mac).setNegativeButton("Отмена",null).setPositiveButton("Подключить",(x,y)->{String address=mac.getText().toString().trim().toUpperCase(Locale.ROOT);if(!android.bluetooth.BluetoothAdapter.checkBluetoothAddress(address)){Toast.makeText(this,"Неверный адрес",0).show();return;}prefs.edit().putString("direct_mac",address).apply();beginObd(address);}).show();}}).show();}
 private void beginObd(String mac){java.util.ArrayList<String> perms=new java.util.ArrayList<>();if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED)perms.add("android.permission.POST_NOTIFICATIONS");if(mac!=null&&android.os.Build.VERSION.SDK_INT>=31&&checkSelfPermission("android.permission.BLUETOOTH_CONNECT")!=android.content.pm.PackageManager.PERMISSION_GRANTED)perms.add("android.permission.BLUETOOTH_CONNECT");if(!perms.isEmpty()){requestPermissions(perms.toArray(new String[0]),51);Toast.makeText(this,"Разрешите доступ, затем нажмите Подключить снова",1).show();return;}Intent i=new Intent(this,ObdMonitorService.class);if(mac!=null)i.putExtra("direct_address",mac);startForegroundService(i);}
 private void renderObd(){if(obdStatus==null)return;double d=Double.longBitsToDouble(prefs.getLong("obd_m",0))/1000;long age=android.os.SystemClock.elapsedRealtime()-prefs.getLong("obd_at",0);double speed=Double.longBitsToDouble(prefs.getLong("obd_speed",Double.doubleToLongBits(Double.NaN)));String status=ObdMonitorService.active?prefs.getString("obd_state","Ожидание навигатора"):"Запись выключена";if(ObdMonitorService.active&&(age<0||age>3500))status="Нет свежего ответа навигатора";if(dashStatus!=null)dashStatus.setText(status+" • "+fmt(d)+" км"+(liveThread!=null?" • STAG: тест":""));if(liveThread!=null&&Double.isFinite(speed)&&age>=0&&age<=3500&&speed>1)cancelRead();obdStatus.setText(status+"\nПробег: "+fmt(d)+" км • разрывы: "+prefs.getLong("obd_gaps",0)+(ObdMonitorService.active&&age>=0&&age<=3500&&Double.isFinite(speed)?"\nСкорость OBD: "+fmt(speed)+" км/ч":""));}
 private void cancelRead(){cancelled=true;java.lang.Process p=liveProcess;if(p!=null)p.destroy();}
 private void startRead(){
  if(!visible||liveThread!=null)return;cancelled=false;usbLost=false;usbBefore=usbDevices();lastFrameMs=0;liveFrames=0;liveModel=new FuelModel.Accumulator();liveAge.setText("Ожидание первого пакета");uiHandler.removeCallbacks(ticker);liveButton.setText("Остановить тест");readings.setText("Подключение STAG. Не начинайте движение.");
  Thread t=new Thread(()->{
   String output="";String result="";boolean ok=false;java.lang.Process p=null;
   try{
    String script=load(getAssets().open("stag-read.sh"));
    if(cancelled||!visible)throw new IOException("cancelled");
    p=new ProcessBuilder("su","-c",script).redirectErrorStream(true).start();liveProcess=p;
    if(cancelled||!visible)p.destroy();
    final java.lang.Process proc=p;
    final ByteArrayOutputStream buffer=new ByteArrayOutputStream();
    Thread reader=new Thread(()->{try(BufferedReader in=new BufferedReader(new InputStreamReader(proc.getInputStream(),StandardCharsets.UTF_8))){String line;double sampleTime=Double.NaN;while((line=in.readLine())!=null){java.util.regex.Matcher tm=FuelModel.CLOCK.matcher(line);if(tm.matches())sampleTime=Double.parseDouble(tm.group(1));byte[] b=(line+"\n").getBytes(StandardCharsets.UTF_8);synchronized(buffer){int remaining=48000-buffer.size();if(remaining>0)buffer.write(b,0,Math.min(b.length,remaining));}java.util.regex.Matcher m=Decoder.FRAME.matcher(line);if(m.matches()){try{Decoder.Sample s=Decoder.frame(m.group(1));final long at=android.os.SystemClock.elapsedRealtime();final double time=sampleTime;sampleTime=Double.NaN;runOnUiThread(()->{if(visible&&!cancelled&&liveThread!=null){lastFrameMs=at;liveFrames++;liveModel.add(s,time);showEstimate(liveModel.total,FuelModel.rate(s));String fuel=s.mode==10?"ГАЗ":s.mode==1?"БЕНЗИН":"НЕИЗВЕСТНО";readings.setText("Пакет "+liveFrames+" / 40 • "+fuel+" • "+s.rpm+" об/мин\nГазовые форсунки: "+Arrays.toString(s.gas)+"\nБензиновые: "+Arrays.toString(s.petrol)+"\nСырые единицы, не миллисекунды");liveAge.setText(liveFrames>=40?"Получено 40 пакетов • завершение соединения":"Возраст последнего пакета: 0 с");}});}catch(IllegalArgumentException ignored){}}}}catch(IOException ignored){}},"LPG-read-output");reader.start();
    long deadline=android.os.SystemClock.elapsedRealtime()+75000;
    boolean done=false;while(!cancelled&&visible&&android.os.SystemClock.elapsedRealtime()<deadline){if(p.waitFor(250,java.util.concurrent.TimeUnit.MILLISECONDS)){done=true;break;}}
    if(!done)p.destroy();reader.join(1000);
    synchronized(buffer){output=buffer.toString("UTF-8");}
    ok=done&&!cancelled&&visible&&p.exitValue()==0&&output.contains("PARKED_TEST_OK=1")&&Decoder.parse(output).samples.size()==40;
    result=ok?"Тест чтения завершён. "+(output.contains("LOCAL_SOCKET_PROCESS_EXITED=1")?"Локальный сокет закрыт. ":"")+"Освобождение Bluetooth не подтверждено. Не текущая телеметрия.":"Тест прерван или не завершён. Автоматического повтора нет. Проверьте GPS и Bluetooth перед следующей поездкой.";
   }catch(Exception e){result="Не удалось выполнить тест: "+e.getClass().getSimpleName();}
   finally{if(p!=null&&p.isAlive())p.destroy();liveProcess=null;}
   try(FileOutputStream file=openFileOutput(JOURNAL,MODE_PRIVATE)){file.write(output.getBytes(StandardCharsets.UTF_8));}catch(IOException e){result+=" • журнал не сохранён";}
   final String data=output,msg=result;final boolean pass=ok;
   runOnUiThread(()->{liveThread=null;uiHandler.removeCallbacks(ticker);liveAge.setText("Телеметрия остановлена");liveButton.setText("Читать STAG на стоянке");if(isFinishing()||isDestroyed())return;lastTotal=FuelModel.fromLog(data);showEstimate(lastTotal,Double.NaN);if(pass)showReport(data,msg);else readings.setText(usbLost?"Тест остановлен: изменился список USB-устройств. Проверьте GPS и Bluetooth.":msg);});
  },"LPG-parked-read");liveThread=t;t.start();uiHandler.post(ticker);
 }
 private void showEstimate(FuelModel.Total total,double rate){
  if(dashInstant!=null){double flow=FuelModel.lph(coefficient,rate);dashInstant.setText(Double.isFinite(flow)&&liveThread!=null?fmt(flow)+" л/ч":"— л/ч");}if(total==null){estimated.setText("Расчётный расход: нет данных");return;}
  String s="Учтённая телеметрия: "+fmt(total.seconds)+" с";
  if(total.gapSeconds>0)s+=" • пропуски "+fmt(total.gapSeconds)+" с";
  if(coefficient>0&&total.seconds>0){s+="\nРасчётный средний за сеанс: "+fmt(FuelModel.lph(coefficient,total.meanRate()))+" л/ч\nГаз за учтённый интервал: "+String.format(Locale.ROOT,"%.4f",total.litres(coefficient))+" л";if(Double.isFinite(rate))s+="\nРасчётный мгновенный: "+fmt(FuelModel.lph(coefficient,rate))+" л/ч";}
  else s+="\nРасчётные литры: нужна калибровка";
  estimated.setText(s);
 }
 private static String load(InputStream stream)throws IOException{if(stream==null)throw new IOException("Нет файла");try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1){if(out.size()+n>4000000)throw new IOException("Файл слишком большой");out.write(buf,0,n);}return out.toString("UTF-8");}}
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==2&&result==RESULT_OK&&data!=null&&data.getData()!=null){try(InputStream in=openFileInput(JOURNAL);OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException();byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);Toast.makeText(this,"Журнал сохранён",0).show();}catch(Exception e){error(e);}return;}if(request==1&&result==RESULT_OK&&data!=null&&data.getData()!=null)try{showReport(load(getContentResolver().openInputStream(data.getData())),"Импортированный архив");}catch(Exception e){error(e);}}
 private void showReport(String text,String source){Decoder.Report r=Decoder.parse(text);if(r.samples.isEmpty()){readings.setText("Нет корректных кадров STAG 94");return;}Decoder.Sample s=r.samples.get(r.samples.size()-1);String mode=s.mode==10?"ГАЗ":s.mode==1?"БЕНЗИН":"НЕИЗВЕСТНО ("+s.mode+")";String result=source+"\nКадров: "+r.samples.size()+"; отклонено: "+r.rejected+"\nПоследний кадр: "+mode+" • "+s.rpm+" об/мин\nГазовые форсунки: "+Arrays.toString(s.gas)+"\nБензиновые: "+Arrays.toString(s.petrol)+"\nСчётчики: "+Arrays.toString(s.counters)+"\nПрирост счётчика в журнале: "+(r.counterDelta()<0?"не определён":Long.toString(r.counterDelta()))+" (не литры)";readings.setText(result);prefs.edit().putString("last",result).apply();}
 private double value(EditText e){return Double.parseDouble(e.getText().toString().trim().replace(',','.'));}
 private JSONArray fills(){try{return new JSONArray(prefs.getString("fills","[]"));}catch(Exception e){return new JSONArray();}}
 private void saveFill(){try{double k=value(km),l=value(litres);Decoder.average(l,k);if(k>100000||l>10000)throw new IllegalArgumentException("Проверьте значения");JSONArray a=fills();a.put(new JSONObject().put("km",k).put("l",l));prefs.edit().putString("fills",a.toString()).apply();km.setText("");litres.setText("");refresh();}catch(Exception e){error(e);}}
 private String fmt(double x){return String.format(Locale.forLanguageTag("ru"),"%.2f",x);}
 private void refresh(){JSONArray a=fills();double k=0,l=0;StringBuilder sb=new StringBuilder("История заправок\n");for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o==null)continue;double x=o.optDouble("km"),y=o.optDouble("l");if(!Double.isFinite(x)||!Double.isFinite(y)||x<=0||y<0)continue;k+=x;l+=y;if(i>=a.length()-20)sb.append(fmt(x)).append(" км / ").append(fmt(y)).append(" л = ").append(fmt(Decoder.average(y,x))).append(" л/100 км\n");}if(k>0){average.setText(fmt(Decoder.average(l,k))+" л/100 км");if(dashAvg!=null)dashAvg.setText(fmt(Decoder.average(l,k))+" л/100 км");sb.append("Итого: ").append(fmt(k)).append(" км, ").append(fmt(l)).append(" л");}else {average.setText("— л/100 км");if(dashAvg!=null)dashAvg.setText("— л/100 км");}history.setText(sb.toString());}
 private void error(Exception e){Toast.makeText(this,"Не удалось: "+(e instanceof IllegalArgumentException?"проверьте введённые данные":e.getClass().getSimpleName()),Toast.LENGTH_LONG).show();}
}
