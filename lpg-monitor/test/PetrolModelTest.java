package ua.stag.lpgmonitor;
import java.nio.file.*;
public final class PetrolModelTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void eq(double a,double b){if(!Double.isFinite(a)||Math.abs(a-b)>1e-7)throw new AssertionError(a+" != "+b);}
 public static void main(String[] args)throws Exception{
  Decoder.Report r=Decoder.parse(Files.readString(Paths.get(args[0])));
  for(Decoder.Sample s:r.samples){
   if(s.mode==10){eq(PetrolModel.referenceLph(s),0);check(PetrolModel.gasRate(s)>0);}
   if(s.mode==1){check(PetrolModel.referenceLph(s)>0);eq(PetrolModel.gasRate(s),0);}
  }
  long wall=1800000000000L;BarAverage petrol=new BarAverage(),gas=new BarAverage();
  // Petrol idle first: 1.2 L in one hour, then 100 km on gas at 8 L/100 km.
  for(long t=1000;t<=3601000;t+=1000){
   petrol.accept(wall+t,t,1.2,0,true,1,0,0,1);
   gas.accept(wall+t,t,0,0,true,1,0,0,1);
  }
  for(long t=3602000;t<=7202000;t+=1000){
   double m=(t-3602000)*100/3600.0;
   petrol.accept(wall+t,t,0,100,true,1,0,m,10);
   gas.accept(wall+t,t,8,100,true,1,0,m,10);
  }
  eq(BarAverage.mean(wall+7202000,petrol.start,petrol.count,petrol.litres,petrol.metres,FuelModel.DEFAULT_COEFFICIENT),1.2);
  eq(BarAverage.mean(wall+7202000,gas.start,gas.count,gas.litres,gas.metres,FuelModel.DEFAULT_COEFFICIENT),8);
  petrol.reset(wall+7203000);check(petrol.count==0&&petrol.litres==0);
  // A petrol segment must not dilute or advance the LPG average.
  BarAverage onlyGas=new BarAverage();
  for(long t=1000;t<=31000;t+=1000)onlyGas.acceptGas(wall+t,t,5,60,true,1,0,(t-1000)/60.0,10);
  eq(onlyGas.metres,500);double before=onlyGas.litres;long blocks=onlyGas.count;
  for(long t=32000;t<=92000;t+=1000)onlyGas.acceptGas(wall+t,t,0,60,true,1,0,500+(t-32000)/60.0,1);
  eq(onlyGas.metres,500);eq(onlyGas.litres,before);check(onlyGas.count==blocks);
  for(long t=93000;t<=123000;t+=1000)onlyGas.acceptGas(wall+t,t,5,60,true,1,0,1500+(t-93000)/60.0,10);
  eq(onlyGas.metres,1000);eq(onlyGas.litres,before*2);
  check(OverlayText.gasAccumulated(0,50,12.4,false,1,true).equals("12.4 л/100 км"));
  check(OverlayText.gasAccumulated(0,0,12.4,true,1,true).equals("12.4 л/100 км"));
  check(OverlayText.gasAccumulated(Double.NaN,50,12.4,false,1,false).equals("12.4 л/100 км"));
  check(OverlayText.gasAccumulated(5,50,12.4,false,10,true).equals("12.4 л/100 км"));
  check(OverlayText.gasAccumulated(Double.NaN,50,12.4,false,10,false).equals("12.4 л/100 км"));
  check(OverlayText.gasAccumulated(0,50,12.4,false,0,true).equals("12.4 л/100 км"));
  check(OverlayText.gasAccumulated(1.2,0,12.4,true,10,true).equals("1.2 л/ч"));
  check(OverlayText.gasAccumulated(1.2,0,12.4,true,10,false).equals("12.4 л/100 км"));
  check(OverlayText.gasAccumulated(0,0,Double.NaN,true,1,true).equals("— л/100 км"));
  System.out.println("PASS: fuel mode separation, LPG-only distance, petrol pause, retained LPG average, overlay mode and reset");
 }
}
