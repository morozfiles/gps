package ua.stag.lpgmonitor;
import java.util.*;
import java.util.regex.*;
final class FuelModel {
 // Provisional physical estimate, not a measured or calibrated coefficient.
 // ALEX static-flow table, 2.3 mm (interpolated 66..75 Nl/min at 1 bar).
 // Assumptions: each raw injector unit = 0.01 ms; gas/liquid volume ratio
 // at reference conditions = 0.004; static flow approximates LPG flow.
 // Actual gas composition, pressure, test medium and injector dynamics
 // are not known. Calibrated coefficient always takes priority.
 // Provisional empirical correction from the user's expected warm idle
 // (1.3 L/h) versus the uncalibrated observed 3.05 L/h. Not a measurement.
 static final double LEGACY_COEFFICIENT=70.5/60.0*0.004*0.00001;
 static final double DEFAULT_ESTIMATE_FACTOR=1.3/3.05;
 static final double DEFAULT_COEFFICIENT=LEGACY_COEFFICIENT*DEFAULT_ESTIMATE_FACTOR;
 static double effectiveCoefficient(double c,double estimateFactor){
  return calibrated(c)?c:LEGACY_COEFFICIENT*(Double.isFinite(estimateFactor)&&estimateFactor>=0.05&&estimateFactor<=3?estimateFactor:DEFAULT_ESTIMATE_FACTOR);
 }
 static boolean calibrated(double c){return Double.isFinite(c)&&c>0;}
 static double effectiveCoefficient(double c){return calibrated(c)?c:DEFAULT_COEFFICIENT;}
 static double instantPer100(double lph,double kmh){
  return Double.isFinite(lph)&&lph>=0&&Double.isFinite(kmh)&&kmh>=3&&kmh<=250?100*lph/kmh:Double.NaN;
 }

 // Empirical exposure index, not a physical volume. No assumption about raw time scale.
 static double rate(Decoder.Sample s){
  if(s.rpm>9000||s.rpm<0)return Double.NaN;
  if(s.mode==1)return 0;
  if(s.mode!=10)return Double.NaN;
  long sum=0;for(long x:s.gas){if(x>100000)return Double.NaN;sum+=x;}
  return sum*s.rpm/120.0;
 }
 static final class Total{
  double exposure,seconds,gapSeconds,gasSeconds;int intervals,frames;
  double meanRate(){return seconds>0?exposure/seconds:Double.NaN;}
  double litres(double coefficient){return coefficient>0&&Double.isFinite(coefficient)?exposure*coefficient:Double.NaN;}
 }
 static final Pattern CLOCK=Pattern.compile("^LIVE_OK [0-9]+ uptime=([0-9]+(?:\\.[0-9]+)?)$");
 static final class Accumulator{
  final Total total=new Total();double previousTime=Double.NaN,previousRate=Double.NaN;int previousMode=-1;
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
