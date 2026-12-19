package ua.stag.lpgmonitor;
import java.nio.file.*;
public final class PetrolModelTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void eq(double a,double b){if(!Double.isFinite(a)||Math.abs(a-b)>1e-7)throw new AssertionError(a+" != "+b);}
 static void put(byte[] b,int offset,int count,long value){
  for(int i=count-1;i>=0;i--){b[offset+i]=(byte)value;value>>>=8;}
 }
 static Decoder.Sample frame(int mode,int rpm,int petrol,int gas,int gc){
  byte[] b=new byte[109];put(b,16,2,rpm);put(b,21,1,mode);
  for(int i=0;i<4;i++){put(b,26+4*i,4,petrol);put(b,58+4*i,4,gas);}
  put(b,101,4,gc);return new Decoder.Sample(b);
 }
 static void warmup(){
  // Synthetic unknown mode: real cold-start code is not captured yet.
  Decoder.Sample warm=frame(2,967,554,0,0);
  check(PetrolModel.effectiveMode(warm)==1);
  eq(PetrolModel.referenceLph(warm),PetrolModel.referenceLph(frame(1,967,554,0,0)));
  eq(PetrolModel.gasRate(warm),0);
  check(PetrolModel.effectiveMode(frame(2,967,554,1,0))==0);
  check(PetrolModel.effectiveMode(frame(2,967,554,0,1))==0);
  check(PetrolModel.effectiveMode(frame(2,0,554,0,0))==0);
  check(PetrolModel.effectiveMode(frame(2,967,0,0,0))==0);
  check(PetrolModel.effectiveMode(frame(2,967,30000,0,0))==0);
  check(PetrolModel.effectiveMode(frame(10,967,554,0,0))==10);
  eq(PetrolModel.referenceLph(frame(10,967,554,0,0)),0);
  FuelTotals totals=new FuelTotals();TripCost cost=new TripCost();
  for(long t=1000;t<=121000;t+=1000){
   int mode=PetrolModel.effectiveMode(warm);double lph=PetrolModel.referenceLph(warm);
   totals.accept(t,warm.rpm,mode,0,lph);
   cost.accept(t,warm.rpm,mode,0,lph,57.4,74.2);
  }
  eq(totals.petrol,PetrolModel.referenceLph(warm)/30);
  eq(cost.petrol,totals.petrol);eq(cost.gas,0);
  check(TripCost.cost(cost.started,cost.gas,cost.petrol,cost.gasPrice,cost.petrolPrice)>0);
  check(OverlayText.selectedFuel(10,1,true,0)==10);
  check(OverlayText.selectedFuel(10,1,true,5)==10);
  check(OverlayText.selectedFuel(10,1,true,6)==1);
  check(OverlayText.selectedFuel(1,10,true,6)==10);
 }
 public static void main(String[] args)throws Exception{
  warmup();
  {Decoder.Sample petrol=frame(1,780,470,0,0),lpg=frame(10,780,470,680,19000);
  eq(PetrolModel.referenceLph(petrol),230*780*4*(2.35-0.3)/2000000.0);
  eq(PetrolModel.referenceLph(frame(1,300,470,0,0)),230*300*4*(2.35-0.8)/2000000.0);
  eq(PetrolModel.gasRate(lpg),19000);
  eq(PetrolModel.gasRate(frame(10,2000,310,300,19000)),19000);
  eq(FuelModel.lph(FuelModel.DEFAULT_COEFFICIENT,PetrolModel.gasRate(lpg)),19000.0*3600/(1395177*45));
  eq(PetrolModel.gasRate(frame(10,780,470,680,0)),0);
  McdStream stream=new McdStream();long session=stream.open();
  String line="01 40 39 19 00 75 C0 C4 00 83 00 00 00 00 0F";
  check(Double.isNaN(stream.petrol(petrol,1000)));
  check(!stream.frame(session,line.replace("0F","0E"),1400,null));
  check(stream.frame(session,line,1510,new SpeedMux.Sample(SpeedMux.GPS,"gps",30,1490)));
  check(stream.export().contains("0 30.000 20 117"));
  eq(stream.petrol(petrol,1600)*PetrolModel.PROFILE_FACTOR,FuelDiagnosticPlan.mcdRate(117));
  check(Double.isNaN(stream.petrol(petrol,2900)));
  check(stream.frame(session,line+" <DATA ERROR",3010,null));
  check(Double.isNaN(stream.petrol(lpg,3100)));
  check(Double.isNaN(stream.petrol(petrol,3200)));
  check(stream.frame(session,line,3900,null));
  check(Double.isNaN(stream.petrol(frame(1,3500,600,0,0),3910)));
  stream.close(session);
  check(!stream.frame(session,line,4100,null));
  check(Double.isNaN(stream.petrol(petrol,4150)));
  }
  double profile=PetrolModel.configuredMultiplier(1);
  eq(profile,Math.sqrt(333.5/300));
  eq(PetrolModel.configuredMultiplier(Double.NaN),profile);
  eq(PetrolModel.configuredMultiplier(1.2),1.2);
  eq(PetrolModel.multiplier(profile),profile);
  eq(FuelTotals.petrolLitres(1,profile),profile);
  eq(PetrolModel.FLOW_CC_MIN*profile,230*Math.sqrt(333.5/300));
  // Existing reference volumes are not rewritten or multiplied twice.
  Decoder.Sample cold=frame(4,967,554,0,0);
  double base=PetrolModel.referenceLph(cold);
  check(base>0);eq(base*profile,base*Math.sqrt(333.5/300));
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
  BarAverage onlyPetrol=new BarAverage(),gasSeparate=new BarAverage();
  for(long t=1000;t<=3601000;t+=1000){
   double m=(t-1000)*20/3600.0;
   onlyPetrol.acceptPetrol(wall+t,t,2,20,true,1,0,m,1);
   gasSeparate.acceptGas(wall+t,t,0,20,true,1,0,m,1);
  }
  for(long t=3602000;t<=7202000;t+=1000){
   double m=20000+(t-3602000)*80/3600.0;
   onlyPetrol.acceptPetrol(wall+t,t,0,80,true,1,0,m,10);
   gasSeparate.acceptGas(wall+t,t,8,80,true,1,0,m,10);
  }
  eq(onlyPetrol.metres,20000);eq(onlyPetrol.litres,2);
  eq(gasSeparate.metres,80000);eq(gasSeparate.litres,8);
  eq(BarAverage.mean(wall+7202000,onlyPetrol.start,onlyPetrol.count,onlyPetrol.litres,onlyPetrol.metres,FuelModel.DEFAULT_COEFFICIENT),10);
  eq(BarAverage.mean(wall+7202000,gasSeparate.start,gasSeparate.count,gasSeparate.litres,gasSeparate.metres,FuelModel.DEFAULT_COEFFICIENT),10);
  FuelTotals total=new FuelTotals();
  for(long t=1000;t<=3601000;t+=1000)total.accept(t,800,1,999,1.2);
  for(long t=3602000;t<=7202000;t+=1000)total.accept(t,1800,10,8,999);
  eq(total.petrol,1.2);eq(total.gas,8);
  total.gap();total.accept(9000000,800,10,8,0);eq(total.gas,8);
  total.accept(9001000,0,10,8,0);eq(total.gas,8);
  FuelTotals restored=new FuelTotals();restored.restore(total.gas,total.petrol);
  eq(FuelTotals.gasLitres(restored.gas,FuelModel.DEFAULT_COEFFICIENT*2),16);
  eq(FuelTotals.petrolLitres(restored.petrol,2),2.4);
  onlyPetrol.reset(wall+7203000);eq(restored.petrol,1.2);
  restored.reset();eq(restored.gas,0);eq(restored.petrol,0);
  System.out.println("PASS: separate petrol and LPG distance, retained average, independent persistent litre totals, calibration and reset");
 }
}
