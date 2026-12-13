package ua.stag.lpgmonitor;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

/** Read public price list via HTTPS; no location, device data or credentials sent. */
final class KloPrices {
 private static final ExecutorService executor=Executors.newSingleThreadExecutor();
 private static long nextAttempt;
 private static boolean busy;
 static double gas(SharedPreferences p){return number(p,"klo_gas",KloPriceParser.SEED_GAS);}
 static double petrol(SharedPreferences p){return number(p,"klo_petrol",KloPriceParser.SEED_PETROL);}
 private static double number(SharedPreferences p,String key,double fallback){
  double v=Double.longBitsToDouble(p.getLong(key,Double.doubleToLongBits(fallback)));return TripCost.price(v)?v:fallback;
 }
 static synchronized void refresh(SharedPreferences p){
  long now=SystemClock.elapsedRealtime();
  if(busy||now<nextAttempt)return;
  busy=true;nextAttempt=now+15*60*1000L;
  executor.execute(()->{
   boolean success=false;
   HttpsURLConnection connection=null;
   try{
    connection=(HttpsURLConnection)new URL("https://www.klo.ua/").openConnection();
    connection.setConnectTimeout(8000);connection.setReadTimeout(8000);
    connection.setInstanceFollowRedirects(false);
    connection.setRequestProperty("User-Agent","STAG-LPG-Monitor/0.34");
    if(connection.getResponseCode()!=200)throw new IOException("HTTP");
    ByteArrayOutputStream out=new ByteArrayOutputStream();
    try(InputStream in=connection.getInputStream()){
     byte[] buffer=new byte[8192];int n;
     while((n=in.read(buffer))!=-1){if(out.size()+n>2000000)throw new IOException("size");out.write(buffer,0,n);}
    }
    double[] pair=KloPriceParser.parse(new String(out.toByteArray(),StandardCharsets.UTF_8));
    if(pair==null)throw new IOException("price labels");
    success=p.edit().putLong("klo_gas",Double.doubleToLongBits(pair[0]))
      .putLong("klo_petrol",Double.doubleToLongBits(pair[1])).putLong("klo_price_at",System.currentTimeMillis()).commit();
   }catch(Exception ignored){}
   finally{if(connection!=null)connection.disconnect();synchronized(KloPrices.class){
     busy=false;nextAttempt=SystemClock.elapsedRealtime()+(success?6*60*60*1000L:15*60*1000L);
   }}
  });
 }
 static String description(SharedPreferences p){
  long at=p.getLong("klo_price_at",0);
  String date=at>0?new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",java.util.Locale.ROOT).format(new java.util.Date(at)):"13.12.2026 (начальные цены)";
  return String.format(java.util.Locale.ROOT,"KLO: газ %.2f • А-95 %.2f грн/л • %s",gas(p),petrol(p),date);
 }
}
