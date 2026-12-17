package ua.stag.lpgmonitor;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Android 13 scoped-storage export. No document picker or broad storage permission. */
final class JournalExport {
 static final class Saved {
  final Uri uri; final String name;
  Saved(Uri uri,String name){this.uri=uri;this.name=name;}
 }
 static Saved save(Context context,String journal)throws IOException{
  return save(context,journal,"STAG-telemetry");
 }
 static Saved save(Context context,String journal,String prefix)throws IOException{
  ContentResolver resolver=context.getContentResolver();
  String name=prefix+"-"+new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(new Date())+".txt";
  ContentValues values=new ContentValues();
  values.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
  values.put(MediaStore.MediaColumns.MIME_TYPE,"text/plain");
  values.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/");
  values.put(MediaStore.MediaColumns.IS_PENDING,1);
  Uri uri=null;boolean done=false;
  try(FileInputStream in=context.openFileInput(journal)){
   long remaining=in.getChannel().size();
   if(remaining<=0)throw new IOException("журнал пуст");
   uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
   if(uri==null)throw new IOException("Download недоступен");
   try(OutputStream out=resolver.openOutputStream(uri,"w")){
    if(out==null)throw new IOException("не удалось открыть файл");
    byte[] buffer=new byte[8192];
    while(remaining>0){
     int n=in.read(buffer,0,(int)Math.min(buffer.length,remaining));
     if(n<0)throw new IOException("журнал обновился, повтори сохранение");
     out.write(buffer,0,n);remaining-=n;
    }
   }
   ContentValues ready=new ContentValues();ready.put(MediaStore.MediaColumns.IS_PENDING,0);
   if(resolver.update(uri,ready,null,null)!=1)throw new IOException("не удалось завершить сохранение");
   done=true;return new Saved(uri,name);
  }finally{
   if(!done&&uri!=null)try{resolver.delete(uri,null,null);}catch(Exception ignored){}
  }
 }
}
