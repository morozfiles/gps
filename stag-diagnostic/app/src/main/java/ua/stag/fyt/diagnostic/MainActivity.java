package ua.stag.fyt.diagnostic;
import android.app.Activity;
import android.os.Bundle;
import android.content.*;
import android.content.pm.*;
import android.widget.*;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;
public class MainActivity extends Activity {
 TextView output;
 @Override public void onCreate(Bundle savedState){super.onCreate(savedState);
 LinearLayout l=new LinearLayout(this); l.setOrientation(1); l.setPadding(24,20,24,20);
 TextView title=new TextView(this);title.setText("STAG FYT • диагностика второго Bluetooth");title.setTextSize(24);l.addView(title);
 Button scan=new Button(this);scan.setText("Проверить интерфейсы FYT");l.addView(scan);
 Button probe=new Button(this);probe.setText("Проверить открытие rf_serial");l.addView(probe);
 probe.setOnClickListener(v->{probe.setEnabled(false);new Thread(()->{String result=probePort();runOnUiThread(()->{output.append(result);probe.setEnabled(true);});}).start();});
 Button inspect=new Button(this);inspect.setText("Исследовать API FYT");l.addView(inspect);
 inspect.setOnClickListener(v->{inspect.setEnabled(false);new Thread(()->{String result=inspectApi();runOnUiThread(()->{output.append(result);inspect.setEnabled(true);});}).start();});
 Button monitor=new Button(this);monitor.setText("Запустить журнал Bluetooth FYT");l.addView(monitor);
 monitor.setOnClickListener(v->{if(receiver==null){startMonitor();monitor.setText("Остановить журнал");}else{stopMonitor();monitor.setText("Запустить журнал Bluetooth FYT");}});
 Button ipc=new Button(this);ipc.setText("Проверить канал второго Bluetooth FYT");l.addView(ipc);ipc.setOnClickListener(v->{probeIpc();if(receiver==null)startMonitor();new Thread(()->{String report=inspectApi()+inventoryMethods();runOnUiThread(()->output.append(report));}).start();});
 Button saveReport=new Button(this);saveReport.setText("Сохранить полный отчёт в Download");l.addView(saveReport);saveReport.setOnClickListener(v->{String report=output.getText().toString();try{ContentValues cv=new ContentValues();cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"FYT-diagnostic-report.txt");cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"text/plain");cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,"Download");android.net.Uri u=getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,cv);try(java.io.OutputStream stream=getContentResolver().openOutputStream(u)){stream.write(report.getBytes(java.nio.charset.StandardCharsets.UTF_8));}Toast.makeText(this,"Отчёт сохранён",1).show();}catch(Exception e){output.append(e.toString());}});
 Button export=new Button(this);export.setText("Сохранить системные APK FYT");l.addView(export);
 export.setOnClickListener(v->{export.setEnabled(false);new Thread(()->{String msg;android.net.Uri uri=null;try{
 ContentValues cv=new ContentValues();cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"FYT-system-apps.zip");cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"application/zip");cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,android.os.Environment.DIRECTORY_DOWNLOADS);cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING,1);
 uri=getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,cv);if(uri==null)throw new java.io.IOException("Cannot create Downloads file");
 try(java.io.OutputStream raw=getContentResolver().openOutputStream(uri);java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(raw)){for(String pkg:new String[]{"com.syu.bt","com.syu.ms"}){ApplicationInfo ai=getPackageManager().getApplicationInfo(pkg,0);java.util.ArrayList<String> paths=new java.util.ArrayList<>();paths.add(ai.sourceDir);if(ai.splitSourceDirs!=null)java.util.Collections.addAll(paths,ai.splitSourceDirs);int idx=0;for(String p:paths){zip.putNextEntry(new java.util.zip.ZipEntry(pkg+"-"+(idx++)+".apk"));try(java.io.InputStream in=new java.io.FileInputStream(p)){byte[] b=new byte[32768];int n;while((n=in.read(b))!=-1)zip.write(b,0,n);}zip.closeEntry();}}}
 cv.clear();cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING,0);getContentResolver().update(uri,cv,null,null);String name="FYT-system-apps.zip";try(android.database.Cursor c=getContentResolver().query(uri,new String[]{android.provider.MediaStore.MediaColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())name=c.getString(0);}msg="Сохранено: Download/"+name;
 }catch(Exception e){if(uri!=null)try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}msg="Ошибка: "+e;}
 final String m=msg;runOnUiThread(()->{output.append("\n"+m+"\n");Toast.makeText(this,m,Toast.LENGTH_LONG).show();export.setEnabled(true);});}).start();});
 Button copy=new Button(this);copy.setText("Копировать отчёт");l.addView(copy);
 ScrollView scroll=new ScrollView(this);output=new TextView(this);output.setTextSize(16);scroll.addView(output);l.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(l);
 scan.setOnClickListener(v->check());copy.setOnClickListener(v->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("FYT diagnostic",output.getText()));Toast.makeText(this,"Отчёт скопирован",0).show();});check();}
 final java.util.ArrayList<ServiceConnection> ipcConnections=new java.util.ArrayList<>();
 void probeIpc(){
 output.append("\n=== FYT IPC binder discovery ===\n");
 for(String name:new String[]{"app.ModuleService","app.ToolkitService"}){
 ServiceConnection conn=new ServiceConnection(){
 public void onServiceConnected(ComponentName n,android.os.IBinder b){try{output.append(n.flattenToShortString()+" descriptor="+b.getInterfaceDescriptor()+" alive="+b.isBinderAlive()+"\n");}catch(Exception e){output.append(e+"\n");}}
 public void onServiceDisconnected(ComponentName n){output.append(n+" disconnected\n");}
 public void onNullBinding(ComponentName n){output.append(n+" null binder\n");}
 };
 try{Intent i=new Intent();i.setComponent(new ComponentName("com.syu.ms",name));boolean ok=bindService(i,conn,Context.BIND_AUTO_CREATE);output.append(name+" bind="+ok+"\n");if(ok)ipcConnections.add(conn);}catch(Exception e){output.append(name+" "+e+"\n");}
 }
 }
 String inventoryMethods(){StringBuilder out=new StringBuilder("\n=== IPC method inventory ===\n");for(String pkg:new String[]{"com.syu.bt","com.syu.ms"})try{ApplicationInfo ai=getPackageManager().getApplicationInfo(pkg,0);try(java.util.zip.ZipFile z=new java.util.zip.ZipFile(ai.sourceDir)){java.util.Enumeration<? extends java.util.zip.ZipEntry> en=z.entries();while(en.hasMoreElements()){java.util.zip.ZipEntry e=en.nextElement();if(!e.getName().matches("classes[0-9]*\\.dex"))continue;byte[] d;try(java.io.InputStream in=z.getInputStream(e)){d=in.readAllBytes();}java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN);int so=b.getInt(60),to=b.getInt(68),mo=b.getInt(92),mc=b.getInt(88);for(int i=0;i<mc;i++){int p=mo+i*8;String cls=dexString(d,b,so,b.getInt(to+4*(b.getShort(p)&65535)));String name=dexString(d,b,so,b.getInt(p+4));if(cls.contains("IRemoteToolkit")||cls.contains("IRemoteModule")||cls.contains("Ipc_786")||cls.contains("Ipc_New"))out.append(cls).append(" ").append(name).append(" proto=").append(b.getShort(p+2)&65535).append("\n");}}}}catch(Exception e){out.append(e).append("\n");}return out.toString();}
 String dexString(byte[] d,java.nio.ByteBuffer b,int so,int idx){int p=b.getInt(so+idx*4);while((d[p++]&128)!=0){}int start=p;while(d[p]!=0)p++;return new String(d,start,p-start,java.nio.charset.StandardCharsets.UTF_8);}
 BroadcastReceiver receiver;
 void startMonitor(){
 IntentFilter f=new IntentFilter();
 for(String a:new String[]{"com.bt.ACTION_BT_CONNECTION_CHANGE","com.bt.ACTION_BT_CONNECTION_REQUEST","ACTION_BT_CONNECT_SERVER","com.syu.bt.ACTION_BT_CONNECT_SERVER"})f.addAction(a);
 receiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){StringBuilder s=new StringBuilder("\n").append(new java.util.Date()).append(" ").append(i.getAction());try{Bundle b=i.getExtras();if(b!=null)for(String k:b.keySet()){String low=k.toLowerCase(java.util.Locale.ROOT);if(low.contains("mac")||low.contains("event")||low.contains("state")||low.contains("name")||low.contains("address"))s.append("\n").append(k).append("=").append(String.valueOf(b.get(k)));else s.append("\n").append(k).append(" [value omitted]");}}catch(Exception e){s.append(e);}output.append(s.append("\n").toString());}};
 try{if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(receiver,f,Context.RECEIVER_EXPORTED);else registerReceiver(receiver,f);output.append("\n=== FYT event monitor started ===\n");}catch(Exception e){receiver=null;output.append(e.toString());}
 }
 void stopMonitor(){if(receiver!=null){unregisterReceiver(receiver);receiver=null;output.append("\nMonitor stopped\n");}}
 @Override protected void onDestroy(){stopMonitor();for(ServiceConnection c:ipcConnections)try{unbindService(c);}catch(Exception ignored){}super.onDestroy();}
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=41||result!=RESULT_OK||data==null)return;android.net.Uri uri=data.getData();new Thread(()->{String msg;try(java.io.OutputStream raw=getContentResolver().openOutputStream(uri);java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(raw)){for(String pkg:new String[]{"com.syu.bt","com.syu.ms"}){ApplicationInfo ai=getPackageManager().getApplicationInfo(pkg,0);java.util.ArrayList<String> paths=new java.util.ArrayList<>();paths.add(ai.sourceDir);if(ai.splitSourceDirs!=null)java.util.Collections.addAll(paths,ai.splitSourceDirs);int idx=0;for(String p:paths){zip.putNextEntry(new java.util.zip.ZipEntry(pkg+"-"+(idx++)+".apk"));try(java.io.InputStream in=new java.io.FileInputStream(p)){byte[] b=new byte[32768];int n;while((n=in.read(b))!=-1)zip.write(b,0,n);}zip.closeEntry();}}msg="System APK archive saved";}catch(Exception e){msg=e.toString();}final String m=msg;runOnUiThread(()->output.append("\n"+m+"\n"));}).start();}
 String inspectApi(){
 StringBuilder out=new StringBuilder("\n=== FYT API inventory ===\n");
 for(String pkg:new String[]{"com.syu.bt","com.syu.ms"}){
 try{
 ApplicationInfo ai=getPackageManager().getApplicationInfo(pkg,0);
 out.append(pkg).append("\n");
 java.util.ArrayList<String> paths=new java.util.ArrayList<>();paths.add(ai.sourceDir);if(ai.splitSourceDirs!=null)java.util.Collections.addAll(paths,ai.splitSourceDirs);
 java.util.TreeSet<String> hits=new java.util.TreeSet<>();
 for(String path:paths)try(java.util.zip.ZipFile zip=new java.util.zip.ZipFile(path)){
 java.util.Enumeration<? extends java.util.zip.ZipEntry> en=zip.entries();
 while(en.hasMoreElements()){java.util.zip.ZipEntry e=en.nextElement();String n=e.getName();if(!n.matches("classes[0-9]*\\.dex"))continue;
 if(e.getSize()>40000000)continue;
 java.io.ByteArrayOutputStream buf=new java.io.ByteArrayOutputStream();try(java.io.InputStream in=zip.getInputStream(e)){byte[] b=new byte[8192];int k;while((k=in.read(b))!=-1){buf.write(b,0,k);if(buf.size()>40000000)break;}}
 byte[] d=buf.toByteArray();if(d.length<112)continue;java.nio.ByteBuffer bb=java.nio.ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN);int count=bb.getInt(56),off=bb.getInt(60);
 if(count<0||count>2000000||off<0||off+4L*count>d.length)continue;
 for(int i=0;i<count;i++){int p=bb.getInt(off+4*i);if(p<0||p>=d.length)continue;while(p<d.length&&(d[p++]&128)!=0){}int start=p;while(p<d.length&&d[p]!=0&&p-start<240)p++;if(p>=d.length||p-start>=240)continue;String str=new String(d,start,p-start,java.nio.charset.StandardCharsets.UTF_8);String low=str.toLowerCase(java.util.Locale.ROOT);
 if(low.contains("spp")||low.contains("rf_serial")||low.contains("rfcomm")||low.contains("bt_serial")||low.contains("imodule")||low.contains("itoolkit")||low.contains("bluetoothconnect")||low.contains("btconnect")||low.contains("bt_connect")||low.contains("btpair")||low.contains("bt_pair")||low.contains("modulemanager")||low.contains("moduleproxy")||low.contains("btmodule")||low.contains("bluetooth")&&low.contains("syu")||low.contains("action_bt")||low.contains("extra_bt")||low.contains("serialport")||low.contains("sendcmd")||low.contains("bt_cmd")){if(str.matches("[ -~]+"))hits.add(str);}
 }
 }}
 int printed=0;for(String h:hits){if(printed++>=250){out.append("Truncated\n");break;}out.append(h).append("\n");}out.append("Matches: ").append(hits.size()).append("\n");
 }catch(Exception e){out.append(e.toString()).append("\n");}
 }
 out.append("Static APK inspection only. No service calls, no serial writes, no Bluetooth API.\n");return out.toString();
 }
 String probePort(){
 StringBuilder s=new StringBuilder("\n\n=== rf_serial: открытие без передачи данных ===\n");
 for(int mode:new int[]{OsConstants.O_RDONLY,OsConstants.O_RDWR}){
 java.io.FileDescriptor fd=null;
 try{fd=Os.open("/dev/rf_serial",mode|OsConstants.O_NONBLOCK|OsConstants.O_NOCTTY,0);
 s.append(mode==OsConstants.O_RDONLY?"READ ONLY":"READ WRITE").append(": OPEN OK\n");
 android.system.StructStat st=Os.fstat(fd);s.append("mode=").append(Integer.toOctalString(st.st_mode)).append("\n");
 }catch(Exception e){s.append(e.toString()).append("\n");}
 finally{if(fd!=null)try{Os.close(fd);s.append("CLOSED\n");}catch(Exception e){s.append(e.toString()).append("\n");}}
 }
 s.append("\n=== FYT services ===\n");
 for(String pkg:new String[]{"com.syu.bt","com.syu.ms"}){
 try{PackageInfo info=getPackageManager().getPackageInfo(pkg,PackageManager.GET_SERVICES);
 if(info.services!=null)for(ServiceInfo svc:info.services)s.append(svc.name).append(" exported=").append(svc.exported).append(" permission=").append(svc.permission).append("\n");
 }catch(Exception e){s.append(e.toString()).append("\n");}
 }
 s.append("No bytes read or written; no Bluetooth API used.\n");return s.toString();
 }
 void check(){StringBuilder s=new StringBuilder();
 s.append("Android ").append(android.os.Build.VERSION.RELEASE).append(" / ").append(android.os.Build.MODEL).append("\n");
 s.append("Проверка метаданных, без открытия портов и Bluetooth API.\n\n");
 for(String p:new String[]{"/dev/rf_serial","/dev/BT_serial","/dev/auto_serial","/dev/ttyS0","/dev/ttyS1","/dev/ttyS2","/dev/ttyS3","/dev/ttyUSB0"}){
 s.append(p).append("\n");try{android.system.StructStat st=Os.stat(p);s.append(" mode=").append(Integer.toOctalString(st.st_mode)).append(" uid=").append(st.st_uid).append(" gid=").append(st.st_gid).append("\n");}catch(Exception e){s.append(e.toString()).append("\n");}
 for(int m:new int[]{OsConstants.R_OK,OsConstants.W_OK}){try{s.append(m==OsConstants.R_OK?" read: ":" write: ").append(Os.access(p,m)).append("\n");}catch(Exception e){s.append(e.toString()).append("\n");}}
 }
 for(String pkg:new String[]{"com.syu.bt","com.syu.ms","com.syu.bt2","com.syu.bluetooth"}){try{ApplicationInfo a=getPackageManager().getApplicationInfo(pkg,0);s.append(pkg).append(" installed: ").append(a.sourceDir).append("\n");}catch(Exception e){s.append(pkg).append(" not visible\n");}}
 s.append("\nOBD не затронут. Команды STAG не отправлялись.");output.setText(s);}
}
