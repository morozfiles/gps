package ua.stag.lpgmonitor;

/** Equal-weight completed 30 s moving blocks, not an average of averages
 * with unequal historical weights. Wall clock is used only for expiry;
 * elapsed realtime is used for measured intervals. Raw rates use the
 * default coefficient so later calibration applies uniformly to history.
 */
final class BarAverage {
 static final long PERIOD_MS=48L*60*60*1000, BLOCK_MS=30000, IDLE_MS=180000, MAX_GAP_MS=3000;
 long start,count;double sum,partArea,partMs;
 private long prevAt=-1,idleSince=-1,prevGaps;
 private int prevSource;
 private double prevValue=Double.NaN,prevSpeed=Double.NaN;
 void restore(long start,long count,double sum,double area,double ms){
  this.start=start;this.count=Math.max(0,count);
  this.sum=Double.isFinite(sum)&&sum>=0?sum:0;
  if(this.count==0||!Double.isFinite(sum)||sum<0){this.count=0;this.sum=0;}
  if(Double.isFinite(area)&&area>=0&&Double.isFinite(ms)&&ms>=0&&ms<BLOCK_MS){partArea=area;partMs=ms;}
  else{partArea=0;partMs=0;}
  breakContinuity();
 }
 static boolean current(long wall,long start){return start>0&&wall>=start&&wall-start<PERIOD_MS;}
 void expire(long wall){if(start!=0&&!current(wall,start)){start=0;count=0;sum=0;partArea=0;partMs=0;breakContinuity();}}
 void breakContinuity(){prevAt=-1;idleSince=-1;prevValue=Double.NaN;prevSpeed=Double.NaN;}
 void accept(long wall,long at,double lph,double speed,boolean valid,int source,long gaps){
  expire(wall);
  if(!valid||!SpeedMux.speedOK(speed)||!Double.isFinite(lph)||lph<0||source<=0){breakContinuity();return;}
  double value=FuelModel.instantPer100(lph,speed);
  if(start==0&&Double.isFinite(value))start=wall;
  long dt=at-prevAt;
  boolean continuous=prevAt>=0&&dt>0&&dt<=MAX_GAP_MS&&source==prevSource&&gaps==prevGaps;
  if(speed<=1.0){
   if(!continuous||!Double.isFinite(prevSpeed)||prevSpeed>1.0||idleSince<0)idleSince=at;
  }else idleSince=-1;
  if(continuous&&Double.isFinite(value)&&Double.isFinite(prevValue)){
   // Linear interpolation splits the last sample exactly at a block boundary.
   double elapsed=0;
   while(elapsed<dt){
    double take=Math.min(dt-elapsed,BLOCK_MS-partMs);
    double a=prevValue+(value-prevValue)*elapsed/dt;
    double b=prevValue+(value-prevValue)*(elapsed+take)/dt;
    partArea+=(a+b)*0.5*take;partMs+=take;elapsed+=take;
    if(partMs>=BLOCK_MS-0.000001){sum+=partArea/BLOCK_MS;count++;partMs=0;partArea=0;}
   }
  }
  prevAt=at;prevValue=value;prevSpeed=speed;prevSource=source;prevGaps=gaps;
 }
 boolean hourly(long at){return idleSince>=0&&prevAt>=0&&at>=prevAt&&at-prevAt<=MAX_GAP_MS&&at-idleSince>=IDLE_MS;}
 static double mean(long wall,long start,long count,double sum,double coef){
  return current(wall,start)&&count>0&&Double.isFinite(sum)&&sum>=0&&Double.isFinite(coef)&&coef>0?sum/count*coef/FuelModel.DEFAULT_COEFFICIENT:Double.NaN;
 }
}
