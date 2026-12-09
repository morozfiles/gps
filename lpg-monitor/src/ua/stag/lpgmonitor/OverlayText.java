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
 static String accumulated(double lph,double speed,double mean,boolean idle){
  if(!Double.isFinite(lph)||lph<0||!SpeedMux.speedOK(speed))return "— л/100 км";
  if(idle&&speed<=1.0)return String.format(Locale.US,"%.1f л/ч",lph);
  return Double.isFinite(mean)&&mean>=0?String.format(Locale.US,"%.1f л/100 км",mean):"— л/100 км";
 }
 static String unavailable(int mode){return mode==1?"— л/ч":mode==2?"— л/100 км  — л/ч":"— л/100 км";}
 // These ranges are shared by the Android renderer and plain Java tests.
 static final float LITRE_SCALE=0.82f, DISTANCE_SCALE=0.62f;
 static int distanceUnitStart(String text){return text.indexOf("л/100 км");}
 static boolean fresh(long now,long at,long max){return at>0&&now>=at&&now-at<=max;}
}
