package ua.stag.lpgmonitor;
import java.util.*;
import java.util.regex.*;
final class FuelModel {
 // STAG GAS COMPUTER 0.60.1: PID_GC_INST_TIME decoder multiplies
 // signed BE32 by 10; UI divides by (capacity.a * 10) and capacity.b,
 // then multiplies by 3600 for L/h. The factors of ten cancel.
 // Captured controller configuration PID 0x7C, 2026-12-05:
 // 00 15 49 E9 00 2D, from checksum-verified 0x96 response.
 static final int CAPACITY_A=1395177,CAPACITY_B=45;
 static final double DEFAULT_COEFFICIENT=1.0/((double)CAPACITY_A*CAPACITY_B);
 static boolean calibrated(double c){return Double.isFinite(c)&&c>0;}
 static double effectiveCoefficient(double c){return calibrated(c)?c:DEFAULT_COEFFICIENT;}
 static double instantPer100(double lph,double kmh){
  return Double.isFinite(lph)&&lph>=0&&Double.isFinite(kmh)&&kmh>=5&&kmh<=180?100*lph/kmh:Double.NaN;
 }
 static double rate(Decoder.Sample s){
  // Use native GC instant time directly, not injector duration or RPM.
  return s.gcInstant>=0?(double)s.gcInstant:Double.NaN;
 }
 static final class Total{
  double exposure,seconds,gapSeconds,gasSeconds;int intervals,frames;
  double meanRate(){return seconds>0?exposure/seconds:Double.NaN;}
  double litres(double coefficient){return coefficient>0&&Double.isFinite(coefficient)?exposure*coefficient:Double.NaN;}
 }
 static final Pattern CLOCK=Pattern.compile("^LIVE_OK [0-9]+ uptime=([0-9]+(?:\\.[0-9]+)?)$");
 static final class Accumulator{
  final Total total=new Total();double previousTime=Double.NaN,previousRate=Double.NaN;int previousMode=-1;
  void discontinuity(){previousTime=Double.NaN;previousRate=Double.NaN;previousMode=-1;total.gapSeconds+=2;}
  void add(Decoder.Sample s,double time){
   double r=rate(s);total.frames++;
   if(Double.isFinite(previousTime)&&Double.isFinite(time)){
    double dt=time-previousTime;
    if(dt>0&&dt<=3&&previousMode==s.mode&&Double.isFinite(r)&&Double.isFinite(previousRate)){
     total.exposure+=(r+previousRate)*dt/2;total.seconds+=dt;if(s.mode==10)total.gasSeconds+=dt;total.intervals++;
    }else if(dt>0)total.gapSeconds+=dt;
   }
   previousTime=time;previousRate=r;previousMode=s.mode;
  }
 }
 static Total fromLog(String log){
  Accumulator a=new Accumulator();double time=Double.NaN;
  for(String line:log.split("\\r?\\n")){
   Matcher t=CLOCK.matcher(line),m=Decoder.FRAME.matcher(line);
   if(t.matches()){time=Double.parseDouble(t.group(1));}
   else if(m.matches()){try{a.add(Decoder.frame(m.group(1)),time);}catch(IllegalArgumentException ignored){}time=Double.NaN;}
  }
  return a.total;
 }
 static double calibrate(double referenceLph,double indexRate){
  if(!Double.isFinite(referenceLph)||referenceLph<=0||referenceLph>200||!Double.isFinite(indexRate)||indexRate<=0)throw new IllegalArgumentException("Invalid calibration");
  return referenceLph/(3600*indexRate);
 }
 static double lph(double coefficient,double rate){return coefficient>0&&Double.isFinite(coefficient)&&Double.isFinite(rate)?3600*coefficient*rate:Double.NaN;}
}
