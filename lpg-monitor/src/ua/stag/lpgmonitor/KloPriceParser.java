package ua.stag.lpgmonitor;
import java.util.regex.*;
/** Parse only explicit regular A-95 and LPG price labels, never premium grades. */
final class KloPriceParser {
 static final double SEED_GAS=59.40,SEED_PETROL=75.20;
 static double[] parse(String html){
  String s=html.replaceAll("(?is)<(script|style)\\b[^>]*>.*?</\\1\\s*>"," ")
   .replaceAll("(?s)<[^>]+>"," ").replaceAll("(?i)&(?:nbsp|#160|#xa0);"," ")
   .replaceAll("(?i)&(?:ndash|#8211);","-").replace('\u00a0',' ').replaceAll("\\s+"," ");
  double gas=find(s,"Газ"),petrol=find(s,"[АA]\\s*[-–—]\\s*95");
  return TripCost.price(gas)&&TripCost.price(petrol)?new double[]{gas,petrol}:null;
 }
 private static double find(String s,String label){
  Matcher m=Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])"+label+"\\s*(\\d{1,3}[,.]\\d{2})\\s*грн(?![\\p{L}])").matcher(s);
  double result=Double.NaN;
  while(m.find()){
   double v=Double.parseDouble(m.group(1).replace(',','.'));
   if(Double.isFinite(result)&&Math.abs(result-v)>0.001)return Double.NaN;
   result=v;
  }
  return result;
 }
}
