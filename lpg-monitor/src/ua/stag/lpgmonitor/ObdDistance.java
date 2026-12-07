package ua.stag.lpgmonitor;
final class ObdDistance {
 String epoch;
 double lastMetres, distance;
 long lastGaps, gaps;
 boolean linked;
 boolean accept(String e,boolean valid,double metres,long discontinuities){
  if(!valid||e==null||e.isEmpty()||!Double.isFinite(metres)||metres<0||discontinuities<0){lost();return false;}
  if(linked&&e.equals(epoch)&&metres>=lastMetres&&discontinuities>=lastGaps){
   distance+=metres-lastMetres;gaps+=discontinuities-lastGaps;
  }else if(linked){gaps++;}
  linked=true;epoch=e;lastMetres=metres;lastGaps=discontinuities;return true;
 }
 void lost(){if(linked){gaps++;linked=false;}}
}