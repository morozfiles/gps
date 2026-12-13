package ua.stag.lpgmonitor;
public final class BarAverageTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void eq(double a,double b){if(Math.abs(a-b)>1e-7||!Double.isFinite(a))throw new AssertionError(a+" != "+b);}
 static void sample(BarAverage b,long wall,long t,double lph,double speed,double metres){b.accept(wall+t,t,lph,speed,true,SpeedMux.GPS,0,metres,10);}
 static double mean(BarAverage b,long wall){return BarAverage.mean(wall,b.start,b.count,b.litres,b.metres,FuelModel.DEFAULT_COEFFICIENT);}
 static BarAverage restore(BarAverage b){BarAverage r=new BarAverage();r.restore(b.start,b.count,b.litres,b.metres,b.partLitres,b.partMetres,b.partMs);return r;}
 public static void main(String[] args){
  long wall=1800000000000L;BarAverage b=new BarAverage();
  // 100 km at 100 km/h using 8 L, then 1 h stationary using 1.2 L.
  for(long t=1000;t<=3601000;t+=1000)sample(b,wall,t,8,100,(t-1000)/3600.0*100);
  check(b.count==120);eq(b.litres,8);eq(b.metres,100000);eq(mean(b,wall+3601000),8);
  b.breakContinuity();
  for(long t=3602000;t<=7202000;t+=1000){sample(b,wall,t,1.2,0,100000);check(b.hourly(t)==(t>=3782000));}
  check(b.count==240);eq(b.litres,9.2);eq(b.metres,100000);eq(mean(b,wall+7202000),9.2);
  BarAverage restored=restore(b);eq(mean(restored,wall+7300000),9.2);check(!restored.hourly(1000));
  // Cold start: stationary fuel first, then 1 km at 10 L/100 km.
  BarAverage cold=new BarAverage();
  for(long t=1000;t<=3601000;t+=1000)sample(cold,wall,t,1.2,0,0);
  eq(cold.litres,1.2);check(Double.isNaN(mean(cold,wall+3601000)));
  cold.breakContinuity();
  for(long t=3602000;t<=3662000;t+=1000)sample(cold,wall,t,6,60,(t-3602000)/60.0);
  eq(cold.metres,1000);eq(cold.litres,1.3);eq(mean(cold,wall+3662000),130);
  // Weighted by distance: 30s at 50 km/h then 30s at 100 km/h, same l/h.
  BarAverage weighted=new BarAverage();
  for(long t=1000;t<=31000;t+=1000)sample(weighted,wall,t,5,50,(t-1000)*50/3600.0);
  weighted.breakContinuity();
  for(long t=32000;t<=62000;t+=1000)sample(weighted,wall,t,5,100,30000*50/3600.0+(t-32000)*100/3600.0);
  eq(mean(weighted,wall+62000),20.0/3.0);
  // Preserve unfinished stationary block across restart, no fake sleep fuel.
  BarAverage partial=new BarAverage();
  for(long t=1000;t<=16000;t+=1000)sample(partial,wall,t,1.2,0,0);
  check(partial.count==0);eq(partial.partMs,15000);
  BarAverage resumed=restore(partial);
  for(long t=1000;t<=16000;t+=1000)sample(resumed,wall+100000,t,1.2,0,0);
  check(resumed.count==1);eq(resumed.litres,0.01);
  resumed.accept(wall+120000,20000,1.2,0,false,0,0,0,10);
  sample(resumed,wall+120000,21000,1.2,0,0);eq(resumed.partMs,0);
  check(Double.isNaN(mean(b,b.start+BarAverage.PERIOD_MS)));
  restored.expire(b.start+BarAverage.PERIOD_MS);check(restored.count==0&&restored.partMs==0&&restored.litres==0);
  check(OverlayText.accumulated(1.2,0,9.2,false).equals("9.2 л/100 км"));
  check(OverlayText.accumulated(1.2,0,9.2,true).equals("1.2 л/ч"));
  check(OverlayText.accumulated(4,50,9.2,true).equals("9.2 л/100 км"));
  check(OverlayText.accumulated(Double.NaN,Double.NaN,9.2,false).equals("9.2 л/100 км"));
  check(OverlayText.accumulated(Double.NaN,Double.NaN,Double.NaN,false).equals("— л/100 км"));
  // Reset during live reading, with an unfinished block and a large
  // existing odometer. Only post-reset intervals enter the new period.
  BarAverage reset=restore(b);
  sample(reset,wall,7300000,4,50,100000);
  sample(reset,wall,7301000,4,50,100014);
  check(reset.partMs>0);
  long newStart=wall+7301500;
  reset.reset(newStart);
  check(reset.start==newStart&&reset.count==0&&reset.litres==0&&reset.metres==0&&reset.partMs==0&&reset.partLitres==0&&reset.partMetres==0);
  check(Double.isNaN(mean(reset,newStart)));
  for(long t=7302000;t<=7332000;t+=1000)sample(reset,wall,t,4,50,100028+(t-7302000)*50/3600.0);
  eq(mean(reset,wall+7332000),8);
  BarAverage resetRestored=restore(reset);eq(mean(resetRestored,wall+7332000),8);
  check(Double.isNaN(mean(resetRestored,newStart+BarAverage.PERIOD_MS)));
  check(OverlayText.average(9.24).equals(OverlayText.accumulated(1.2,50,9.24,false)));
  check(OverlayText.average(9.24).equals("9.2 л/100 км"));
  check(OverlayText.hourly(1.2).equals("1.2 л/ч"));
  check(OverlayText.hourly(Double.NaN).equals("— л/ч"));
  check(OverlayText.average(Double.NaN).equals("— л/100 км"));
  // Idle mode changes the tray only, not the dashboard average.
  check(OverlayText.accumulated(1.2,0,9.24,true).equals("1.2 л/ч"));
  check(OverlayText.average(9.24).equals("9.2 л/100 км"));
  System.out.println("PASS: total litres/distance, idle fuel, weighted distance, partial persistence, manual reset, 48h expiry and shared dashboard values");
 }
}
