package ua.stag.lpgmonitor;
/** A single speed/distance stream; no extrapolation across invalid samples or source changes. */
final class SpeedMux {
 static final int GPS=1,NAV=2,OBD=3,ACTIVE=1,INACTIVE=2,UNKNOWN=0;
 static final long MAX_AGE=3500;
 static boolean speedOK(double v){return Double.isFinite(v)&&v>=0&&v<=180;}
 static final class Sample {
  final int source;final String epoch;final double speed;final long at;
  Sample(int s,String e,double v,long t){source=s;epoch=e;speed=v;at=t;}
  boolean valid(long now){return speedOK(speed)&&at>0&&now>=at&&now-at<=MAX_AGE;}
 }
 static Sample choose(long now,Sample gps,Sample nav,Sample obd,int navState){
  // Prefer the running navigator's fresh feed, otherwise keep GNSS as a fallback.
  if(navState!=INACTIVE&&nav!=null&&nav.valid(now))return nav;
  if(gps!=null&&gps.valid(now))return gps;
  return navState==INACTIVE&&obd!=null&&obd.valid(now)?obd:null;
 }
 static boolean mayOpenObd(long now,Sample gps,Sample nav,int navState){
  return navState==INACTIVE&&(gps==null||!gps.valid(now))&&(nav==null||!nav.valid(now));
 }
 /** Connection hysteresis is separate from measurement freshness. Never
  * extend sample lifetime or integrate distance just to avoid a reconnect.
  */
 static final class FallbackGate {
  static final long LOSS_CONFIRM_MS=5000L,RETRY_MS=12000L;
  private long absentSince=-1,retryAt;
  void resetLoss(){absentSince=-1;}
  boolean observe(long now,Sample gps,Sample nav,int navState){
   if(!mayOpenObd(now,gps,nav,navState)){resetLoss();return false;}
   if(absentSince<0||now<absentSince)absentSince=now;
   return now-absentSince>=LOSS_CONFIRM_MS;
  }
  boolean canAttempt(long now){return now>=retryAt;}
  void attempted(long now){retryAt=now+RETRY_MS;}
  long remaining(long now){return absentSince<0?LOSS_CONFIRM_MS:Math.max(0,LOSS_CONFIRM_MS-(now-absentSince));}
 }
 double distance;long gaps;private Sample previous;private boolean outage;
 void accept(Sample next,long now){
  if(next==null||!next.valid(now)){if(!outage)gaps++;outage=true;previous=null;return;}
  if(previous!=null){
   long dt=next.at-previous.at;
   if(next.source!=previous.source||!next.epoch.equals(previous.epoch)||dt<0||dt>MAX_AGE)gaps++;
   else if(dt>0)distance+=(next.speed+previous.speed)*0.5*dt/3600.0;
  }
  previous=next;outage=false;
 }
}
