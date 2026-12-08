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
  System.out.println("PASS: overlay formatting, units, stale readings and speed limit");
 }
}
