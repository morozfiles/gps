package ua.stag.lpgmonitor;

/** Independent lifetime measured fuel volumes; no speed or distance required.
 * Store reference litres so the same local calibration as the average applies.
 * Only integrate contiguous valid readings of the same confirmed fuel mode.
 */
final class FuelTotals {
 double gas,petrol;
 private long prevAt=-1;
 private int prevMode;
 private double prevLph;
 static boolean valid(double x){return Double.isFinite(x)&&x>=0;}
 void restore(double g,double p){gas=valid(g)?g:0;petrol=valid(p)?p:0;gap();}
 void reset(){restore(0,0);}
 void gap(){prevAt=-1;}
 void accept(long at,int rpm,int mode,double gasLph,double petrolLph){
  double lph=mode==10?gasLph:mode==1?petrolLph:Double.NaN;
  if(rpm<=0||rpm>9000||!valid(lph)){gap();return;}
  long dt=at-prevAt;
  if(prevAt>=0&&dt>0&&dt<=BarAverage.MAX_GAP_MS&&prevMode==mode){
   double litres=(prevLph+lph)*0.5*dt/3600000.0;
   if(mode==10)gas+=litres;else petrol+=litres;
  }
  prevAt=at;prevMode=mode;prevLph=lph;
 }
 static double gasLitres(double reference,double c){return reference*c/FuelModel.DEFAULT_COEFFICIENT;}
 static double petrolLitres(double reference,double k){return reference*PetrolModel.multiplier(k);}
}
