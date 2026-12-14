package ua.stag.lpgmonitor;
public final class OverlayTextTest {
 static void eq(String a,String b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
 public static void main(String[] args){
  eq(OverlayText.format(4.2,50,false,Double.NaN,0),"8.4 л/100 км");
  eq(OverlayText.format(1.3,0,false,Double.NaN,0),"1.3 л/ч");
  eq(OverlayText.format(1.3,181,false,Double.NaN,0),"1.3 л/ч");
  eq(OverlayText.format(1.3,Double.NaN,true,9.5,0),"1.3 л/ч");
  eq(OverlayText.format(4.2,50,true,9.5,0),"9.5 л/100 км");
  eq(OverlayText.format(4.2,50,true,9.5,2),"9.5 л/100 км  4.2 л/ч");
  eq(OverlayText.format(4.2,50,true,9.5,1),"4.2 л/ч");
  eq(OverlayText.format(Double.NaN,50,true,9.5,0),"— л/100 км");
  eq(OverlayText.format(Double.NaN,50,true,9.5,1),"— л/ч");
  eq(OverlayText.format(Double.NaN,50,true,9.5,2),"— л/100 км  — л/ч");
  eq(OverlayText.format(1.3,Double.NaN,false,Double.NaN,2),"— л/100 км  1.3 л/ч");
  if(!OverlayText.fresh(4000,1000,3000)||OverlayText.fresh(4001,1000,3000)||OverlayText.fresh(1000,0,3000))throw new AssertionError("freshness");
  if(OverlayText.distanceUnitStart("8.4 л/100 км")!=4||OverlayText.distanceUnitStart("9.5 л/100 км  4.2 л/ч")!=4||OverlayText.distanceUnitStart("1.3 л/ч")!=-1)throw new AssertionError("unit ranges");
  if(!(OverlayText.DISTANCE_SCALE<OverlayText.LITRE_SCALE&&OverlayText.LITRE_SCALE<1f))throw new AssertionError("unit scale");
  if(OverlayText.indicatorMode(10,true,800)!=10||OverlayText.indicatorMode(1,true,800)!=1
     ||OverlayText.indicatorMode(10,false,800)!=0||OverlayText.indicatorMode(1,true,0)!=0
     ||OverlayText.indicatorMode(0,true,800)!=0)throw new AssertionError("fuel indicator");
  if(OverlayText.indicatorColor(10)!=0xff52e68a||OverlayText.indicatorColor(1)!=0xff429bff
     ||OverlayText.indicatorColor(0)!=0xff919ba6||OverlayText.gasTextColor(10)!=0xffffffff
     ||OverlayText.gasTextColor(1)!=0xffb8b8b8)throw new AssertionError("fuel colors");
  eq(OverlayText.gasAccumulated(0,50,12.4,false,1,true),"12.4 л/100 км");
  int selected=OverlayText.selectedFuel(10,1,true,0);
  if(selected!=10||OverlayText.selectedFuel(10,1,true,5)!=10)throw new AssertionError("warmup");
  selected=OverlayText.selectedFuel(selected,1,true,5.01);
  if(selected!=1||OverlayText.selectedFuel(1,10,true,5)!=1||OverlayText.selectedFuel(1,10,false,30)!=1||OverlayText.selectedFuel(1,10,true,181)!=1||OverlayText.selectedFuel(1,0,true,30)!=1)throw new AssertionError("switch guards");
  eq(OverlayText.selectedConsumption(selected,10,13.5,9.8,1.2,0,true),"9.8 л/100 км");
  selected=OverlayText.selectedFuel(selected,10,true,5.01);
  if(selected!=10)throw new AssertionError("gas threshold");
  eq(OverlayText.selectedConsumption(selected,1,13.5,9.8,0,0,true),"13.5 л/100 км");
  eq(OverlayText.selectedConsumption(selected,10,13.5,9.8,1.2,0,true),"1.2 л/ч");
  if(OverlayText.selectedTextColor(1,1)!=0xffffffff||OverlayText.selectedTextColor(10,1)!=0xffb8b8b8)throw new AssertionError("brightness");
  System.out.println("PASS: equal 5 km/h switching, warmup retention, independent averages and brightness");
 }
}
