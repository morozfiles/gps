package ua.stag.lpgmonitor;

/** Engine-cycle fuel totals, independent of any speed source. */
final class TripCost {
 boolean started,running,partial;
 double gas,petrol,gasPrice,petrolPrice;
 private long prevAt=-1;
 private double prevGas,prevPetrol;
 private int prevMode;
 static boolean valid(double x){return Double.isFinite(x)&&x>=0;}
 static boolean price(double x){return Double.isFinite(x)&&x>=10&&x<=200;}
 void restore(boolean started,boolean running,boolean partial,double gas,double petrol,double gp,double pp){
  this.started=started;this.running=started&&running;this.partial=partial;
  this.gas=valid(gas)?gas:0;this.petrol=valid(petrol)?petrol:0;gasPrice=gp;petrolPrice=pp;
  prevAt=-1;if(this.running)this.partial=true;
 }
 void finish(){running=false;prevAt=-1;}
 void gap(){if(running)partial=true;prevAt=-1;}
 void accept(long at,int rpm,int mode,double g,double p,double gp,double pp){
  if(rpm==0){finish();return;}
  if(rpm<0||rpm>9000){gap();return;}
  if(!running){
   started=true;running=true;partial=false;gas=0;petrol=0;
   gasPrice=gp;petrolPrice=pp;prevAt=-1;
  }
  // Prices are fixed per trip. If unavailable initially, accept first valid pair.
  if(!price(gasPrice)||!price(petrolPrice)){gasPrice=gp;petrolPrice=pp;}
  if(!valid(g)||!valid(p)){gap();return;}
  long dt=at-prevAt;
  if(prevAt>=0){
   if(dt>0&&dt<=3000&&mode==prevMode){
    gas+=(prevGas+g)*0.5*dt/3600000.0;
    petrol+=(prevPetrol+p)*0.5*dt/3600000.0;
   }else if(dt>0)partial=true;
  }
  prevAt=at;prevGas=g;prevPetrol=p;prevMode=mode;
 }
 static double cost(boolean started,double gas,double petrol,double gp,double pp){
  return started&&valid(gas)&&valid(petrol)&&price(gp)&&price(pp)?gas*gp+petrol*pp:Double.NaN;
 }
 static String display(double cost){return valid(cost)?String.format(java.util.Locale.ROOT,"≈%.0f грн",cost):"— грн";}
 static String overlay(String fuel,boolean showCost,double cost){
  return showCost?fuel+"    "+display(cost):fuel;
 }
}
