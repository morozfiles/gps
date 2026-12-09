package ua.stag.lpgmonitor;
public final class BarAverageTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void eq(double a,double b){if(Math.abs(a-b)>1e-7||!Double.isFinite(a))throw new AssertionError(a+" != "+b);}
 static void sample(BarAverage b,long wall,long t,double lph,double speed){b.accept(wall+t,t,lph,speed,true,SpeedMux.GPS,0);}
 public static void main(String[] args){
  long wall=1800000000000L;BarAverage b=new BarAverage();
  for(long t=1000;t<=31000;t+=1000)sample(b,wall,t,4,50);
  check(b.count==1);eq(b.sum,8);
  b.breakContinuity();
  for(long t=32000;t<=62000;t+=1000)sample(b,wall,t,5,50);
  check(b.count==2);eq(b.sum,18);
  b.breakContinuity();
  for(long t=63000;t<=93000;t+=1000)sample(b,wall,t,6,50);
  check(b.count==3);eq(BarAverage.mean(wall+93000,b.start,b.count,b.sum,FuelModel.DEFAULT_COEFFICIENT),10);
  BarAverage restored=new BarAverage();restored.restore(b.start,b.count,b.sum,b.partArea,b.partMs);
  eq(BarAverage.mean(wall+100000,restored.start,restored.count,restored.sum,FuelModel.DEFAULT_COEFFICIENT),10);
  for(long t=1000;t<=181000;t+=1000){sample(restored,wall+100000,t,1.3,0);check(restored.hourly(t)==(t>=181000));}
  check(restored.count==3);sample(restored,wall+100000,182000,4,50);check(!restored.hourly(182000));
  restored.accept(wall+283000,183000,1.3,0,false,0,0);check(!restored.hourly(183000));
  check(Double.isNaN(BarAverage.mean(b.start+BarAverage.PERIOD_MS,b.start,b.count,b.sum,FuelModel.DEFAULT_COEFFICIENT)));
  restored.expire(b.start+BarAverage.PERIOD_MS);check(restored.count==0&&restored.partMs==0);
  BarAverage partial=new BarAverage();for(long t=1000;t<=16000;t+=1000)sample(partial,wall,t,4,50);
  check(partial.count==0);eq(partial.partMs,15000);
  BarAverage resumed=new BarAverage();resumed.restore(partial.start,partial.count,partial.sum,partial.partArea,partial.partMs);
  for(long t=1000;t<=16000;t+=1000)sample(resumed,wall+100000,t,4,50);
  check(resumed.count==1);eq(resumed.sum,8);
  check(OverlayText.accumulated(1.3,0,10,false).equals("10.0 л/100 км"));
  check(OverlayText.accumulated(1.3,0,10,true).equals("1.3 л/ч"));
  check(OverlayText.accumulated(4,50,10,true).equals("10.0 л/100 км"));
  check(OverlayText.accumulated(1.3,Double.NaN,10,true).equals("10.0 л/100 км"));
  check(OverlayText.accumulated(Double.NaN,50,10,false).equals("10.0 л/100 км"));
  check(OverlayText.accumulated(4,50,Double.NaN,false).equals("— л/100 км"));
  check(OverlayText.accumulated(Double.NaN,Double.NaN,10,true).equals("10.0 л/100 км"));
  check(OverlayText.accumulated(Double.NaN,Double.NaN,Double.NaN,false).equals("— л/100 км"));
  System.out.println("PASS: 30 second cumulative average, persistence, 48h expiry, 3 minute idle and valid display");
 }
}
