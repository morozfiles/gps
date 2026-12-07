package ua.stag.lpgmonitor;

/** Integrate only overlapping fresh STAG and OBD intervals. */
final class TripFuel {
 double exposure,metres,seconds,uncovered;
 private double lastRate,lastMetres,lastTime=Double.NaN;
 private long lastGaps;
 private boolean lastValid;
 private int lastMode;
 void discontinuity(){lastTime=Double.NaN;lastValid=false;uncovered+=2;}
 void add(double t,double rate,int mode,double m,long gaps,boolean obdValid){
  boolean valid=obdValid&&Double.isFinite(rate)&&Double.isFinite(m)&&m>=0&&gaps>=0;
  if(Double.isFinite(lastTime)){
   double dt=t-lastTime;
   if(dt>0&&dt<=3&&valid&&lastValid&&lastMode==mode&&gaps==lastGaps&&m>=lastMetres){
    double dm=m-lastMetres;
    if(dm<=180.0/3.6*(dt+3)){exposure+=(lastRate+rate)*dt*0.5;metres+=dm;seconds+=dt;}
    else uncovered+=dt;
   }else if(dt>0)uncovered+=dt;
  }
  lastTime=t;lastRate=rate;lastMode=mode;lastMetres=m;lastGaps=gaps;lastValid=valid;
 }
 double average(double c){return c>0&&Double.isFinite(c)&&metres>=100&&seconds>0?100000*exposure*c/metres:Double.NaN;}
}
