package ua.stag.lpgmonitor;

/** Accumulate measured fuel volume and distance, including stopped intervals.
 * Publish completed 30 s blocks; persist the unfinished block across restarts.
 * Fuel volume at the default coefficient allows later calibration uniformly.
 * The old arithmetic mean has no recoverable distance/volume denominator.
 */
final class BarAverage {
 static final long PERIOD_MS=48L*60*60*1000, BLOCK_MS=30000, IDLE_MS=180000, MAX_GAP_MS=3000;
 static final int VERSION=3, PETROL_VERSION=1;
 long start,count;double litres,metres,partLitres,partMetres,partMs;
 private long prevAt=-1,idleSince=-1,prevGaps;
 private int prevSource,prevMode;
 private double prevLph=Double.NaN,prevSpeed=Double.NaN,prevMetres=Double.NaN;
 private static boolean nonnegative(double v){return Double.isFinite(v)&&v>=0;}
 void restore(long start,long count,double litres,double metres,double partialLitres,double partialMetres,double ms){
  this.start=start;this.count=Math.max(0,count);
  this.litres=nonnegative(litres)?litres:0;
  this.metres=nonnegative(metres)?metres:0;
  if(this.count==0||!nonnegative(litres)||!nonnegative(metres)){this.count=0;this.litres=0;this.metres=0;}
  if(nonnegative(partialLitres)&&nonnegative(partialMetres)&&nonnegative(ms)&&ms<BLOCK_MS){
   partLitres=partialLitres;partMetres=partialMetres;partMs=ms;
  }else{partLitres=0;partMetres=0;partMs=0;}
  breakContinuity();
 }
 static boolean current(long wall,long start){return start>0&&wall>=start&&wall-start<PERIOD_MS;}
 // A manual reset also discards the unfinished block and its interval
 // baseline. Never integrate an interval spanning the reset.
 void reset(long wall){start=wall;count=0;litres=0;metres=0;partLitres=0;partMetres=0;partMs=0;breakContinuity();}
 void expire(long wall){if(start!=0&&!current(wall,start))reset(0);}
 void breakContinuity(){prevAt=-1;idleSince=-1;prevLph=Double.NaN;prevSpeed=Double.NaN;prevMetres=Double.NaN;}
 void accept(long wall,long at,double lph,double speed,boolean valid,int source,long gaps,double odometer,int mode){
  expire(wall);
  if(!valid||!SpeedMux.speedOK(speed)||!nonnegative(lph)||!nonnegative(odometer)||source<=0){breakContinuity();return;}
  if(start==0)start=wall;
  long dt=at-prevAt;
  boolean continuous=prevAt>=0&&dt>0&&dt<=MAX_GAP_MS&&source==prevSource&&gaps==prevGaps&&mode==prevMode&&odometer>=prevMetres;
  double dm=odometer-prevMetres;
  if(continuous && dm>180.0/3.6*(dt/1000.0+3.0))continuous=false;
  if(speed<=1.0){
   if(!continuous||!Double.isFinite(prevSpeed)||prevSpeed>1.0||idleSince<0)idleSince=at;
  }else idleSince=-1;
  if(continuous){
   // Integrate litres per hour across time even at zero speed. The same
   // validated odometer delta as TripFuel supplies the distance denominator.
   double elapsed=0;
   while(elapsed<dt){
    double take=Math.min(dt-elapsed,BLOCK_MS-partMs);
    double a=prevLph+(lph-prevLph)*elapsed/dt;
    double b=prevLph+(lph-prevLph)*(elapsed+take)/dt;
    partLitres+=(a+b)*0.5*take/3600000.0;
    partMetres+=dm*take/dt;
    partMs+=take;elapsed+=take;
    if(partMs>=BLOCK_MS-0.000001){
     litres+=partLitres;metres+=partMetres;count++;
     partLitres=0;partMetres=0;partMs=0;
    }
   }
  }
  prevAt=at;prevLph=lph;prevSpeed=speed;prevMetres=odometer;prevSource=source;prevGaps=gaps;prevMode=mode;
 }
 // LPG average uses only LPG-mode intervals, including stationary gas use.
 void acceptGas(long wall,long at,double lph,double speed,boolean valid,int source,long gaps,double odometer,int mode){
  accept(wall,at,lph,speed,valid&&mode==10,source,gaps,odometer,mode);
 }
 // Petrol average must use only petrol-mode distance and volume.
 void acceptPetrol(long wall,long at,double lph,double speed,boolean valid,int source,long gaps,double odometer,int mode){
  accept(wall,at,lph,speed,valid&&mode==1,source,gaps,odometer,mode);
 }
 boolean hourly(long at){return idleSince>=0&&prevAt>=0&&at>=prevAt&&at-prevAt<=MAX_GAP_MS&&at-idleSince>=IDLE_MS;}
 static double mean(long wall,long start,long count,double litres,double metres,double coef){
  // No l/100 km before a measurable distance. Idle litres remain stored.
  return current(wall,start)&&count>0&&nonnegative(litres)&&nonnegative(metres)&&metres>=100.0&&Double.isFinite(coef)&&coef>0
   ?100000.0*litres/metres*coef/FuelModel.DEFAULT_COEFFICIENT:Double.NaN;
 }
}
