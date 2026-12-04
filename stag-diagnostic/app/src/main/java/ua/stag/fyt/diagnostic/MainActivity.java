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
 @Override public void onCreate(Bundle b){super.onCreate(b);
 LinearLayout l=new LinearLayout(this); l.setOrientation(1); l.setPadding(24,20,24,20);
 TextView title=new TextView(this);title.setText("STAG FYT • диагностика второго Bluetooth");title.setTextSize(24);l.addView(title);
 Button scan=new Button(this);scan.setText("Проверить интерфейсы FYT");l.addView(scan);
 Button copy=new Button(this);copy.setText("Копировать отчёт");l.addView(copy);
 ScrollView scroll=new ScrollView(this);output=new TextView(this);output.setTextSize(16);scroll.addView(output);l.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(l);
 scan.setOnClickListener(v->check());copy.setOnClickListener(v->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("FYT diagnostic",output.getText()));Toast.makeText(this,"Отчёт скопирован",0).show();});check();}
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
