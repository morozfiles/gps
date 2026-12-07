package ua.stag.lpgmonitor;
import java.util.Locale;
final class OverlayText {
 static String format(double lph,double speed,boolean calibrated,double mean,int mode){
  if(!Double.isFinite(lph)||lph<0)return "";
  String hourly=String.format(Locale.US,"%.1f л/ч",lph);
  double per=FuelModel.instantPer100(lph,speed);
  if(mode==1)return hourly;
  if(!Double.isFinite(per))return hourly;
  String primary=calibrated&&Double.isFinite(mean)&&mean>=0
    ?String.format(Locale.US,"%.1f л/100 км",mean)
    :String.format(Locale.US,"%.1f л/100 км",per);
  return mode==2?primary+"  "+hourly:primary;
 }
 static boolean fresh(long now,long at,long max){return at>0&&now>=at&&now-at<=max;}
}
