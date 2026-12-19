package ua.stag.lpgmonitor;
import java.util.*;
/** Same-process bridge. Only valid, recent MCD frames may replace the petrol estimate. */
final class McdStream {
 static final McdStream shared=new McdStream();
 private final ArrayDeque<String> rows=new ArrayDeque<>();
 private long session,at,lastStag,petrolSince;
 private int rpm,q=-1,lastMode;
 private double sum;
 private int n;
 private void discard(){sum=0;n=0;}
 synchronized long open(){
  session++;at=0;q=-1;discard();return session;
 }
 synchronized void close(long id){if(id==session)open();}
 synchronized boolean frame(long id,String line,long now,SpeedMux.Sample gps){
  if(id!=session||now<at)return false;
  int value=FuelDiagnosticPlan.mcdQuantity(line);
  if(value<0)return false;
  String hex=line.split("<",2)[0].replaceAll("\\s+","").toUpperCase(Locale.ROOT);
  int engine=(int)Math.round(Integer.parseInt(hex.substring(6,8),16)*31.25);
  int pulse=Integer.parseInt(hex.substring(16,18),16);
  if(now-at>1250||value==65535||engine==0||value==0||q<=0)discard();
  at=now;q=value;rpm=engine;
  if(q!=65535&&rpm>0&&lastMode==1&&now-lastStag<=2000&&now>=lastStag&&now-petrolSince>=500){
   if(n>=6)discard();
   sum+=q;n++;
  }
  boolean fix=gps!=null&&gps.source==SpeedMux.GPS&&gps.valid(now);
  if(rows.size()>=2400)rows.removeFirst();
  rows.addLast(String.format(Locale.ROOT,"%d %d %d %s %d %d %d %d %s",id,now,pulse,
    fix?String.format(Locale.ROOT,"%.3f",gps.speed):"NA",fix?now-gps.at:-1,q,rpm,
    now-lastStag<=2000&&now>=lastStag?lastMode:0,hex));
  return true;
 }
 synchronized String export(){
  if(rows.isEmpty())return "";
  StringBuilder b=new StringBuilder("session elapsed_ms byte9 gps_kmh gps_age_ms Q rpm_est stag_mode raw_hex\n");
  for(String s:rows)b.append(s).append('\n');
  return b.toString();
 }
 // Return reference L/h before the single pressure or user multiplier.
 synchronized double petrol(Decoder.Sample s,long now){
  int mode=PetrolModel.effectiveMode(s);
  if(mode!=lastMode||lastStag==0||now-lastStag>2000||now<lastStag||s.rpm<=0){
   discard();petrolSince=now;
  }
  lastStag=now;lastMode=mode;
  boolean ok=mode==1&&s.rpm>0&&s.rpm<=9000&&rpm>0&&at>0&&now>=at&&now-at<=1250
    &&at-petrolSince>=500&&q>=0&&q<65535&&Math.abs(rpm-s.rpm)<=Math.max(300,s.rpm*0.35);
  double avg=n>0?sum/n:q;
  discard();
  if(!ok)return Double.NaN;
  return FuelDiagnosticPlan.mcdReference(avg);
 }
}
