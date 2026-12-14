package ua.stag.lpgmonitor;
import java.util.Locale;
final class OverlayText {
 static String format(double lph,double speed,boolean calibrated,double mean,int mode){
  if(!Double.isFinite(lph)||lph<0)return unavailable(mode);
  String hourly=String.format(Locale.US,"%.1f л/ч",lph);
  double per=FuelModel.instantPer100(lph,speed);
  if(mode==1)return hourly;
  if(!Double.isFinite(per))return mode==2?"— л/100 км  "+hourly:hourly;
  String primary=calibrated&&Double.isFinite(mean)&&mean>=0
    ?String.format(Locale.US,"%.1f л/100 км",mean)
    :String.format(Locale.US,"%.1f л/100 км",per);
  return mode==2?primary+"  "+hourly:primary;
 }
 static String hourly(double lph){
  return Double.isFinite(lph)&&lph>=0?String.format(Locale.US,"%.1f л/ч",lph):"— л/ч";
 }
 static String average(double mean){
  return Double.isFinite(mean)&&mean>=0?String.format(Locale.US,"%.1f л/100 км",mean):"— л/100 км";
 }
 static String accumulated(double lph,double speed,double mean,boolean idle){
  if(idle&&SpeedMux.speedOK(speed)&&speed<=1.0&&Double.isFinite(lph)&&lph>=0)return hourly(lph);
  return average(mean);
 }
 static String gasAccumulated(double lph,double speed,double mean,boolean idle,int lastFuelMode,boolean fresh){
  // Outside confirmed live LPG mode, display the last accumulated LPG
  // average, not a live hourly reading. The LPG accumulator stays paused.
  if(!fresh||lastFuelMode!=10)return average(mean);
  return accumulated(lph,speed,mean,idle);
 }
 // A stale or stopped engine is not a confirmed active fuel mode.
 static int indicatorMode(int mode,boolean fresh,int rpm){
  return fresh&&rpm>0&&(mode==1||mode==10)?mode:0;
 }
 // Both fuel selections use the same strict movement threshold.
 static int selectedFuel(int previous,int active,boolean speedFresh,double speed){
  return speedFresh&&SpeedMux.speedOK(speed)&&speed>5&&(active==1||active==10)?active:previous==1?1:10;
 }
 static int selectedTextColor(int selected,int active){return selected==active?0xffffffff:0xffb8b8b8;}
 static String selectedConsumption(int selected,int active,double gasMean,double petrolMean,double gasLph,double speed,boolean idle){
  return selected==1?average(petrolMean):active==10?accumulated(gasLph,speed,gasMean,idle):average(gasMean);
 }
 static int indicatorColor(int mode){return mode==10?0xff52e68a:mode==1?0xff429bff:0xff919ba6;}
 static int gasTextColor(int mode){return mode==10?0xffffffff:0xffb8b8b8;}
 static String unavailable(int mode){return mode==1?"— л/ч":mode==2?"— л/100 км  — л/ч":"— л/100 км";}
 // These ranges are shared by the Android renderer and plain Java tests.
 static final float LITRE_SCALE=0.82f, DISTANCE_SCALE=0.62f;
 static int distanceUnitStart(String text){return text.indexOf("л/100 км");}
 static boolean fresh(long now,long at,long max){return at>0&&now>=at&&now-at<=max;}
}
