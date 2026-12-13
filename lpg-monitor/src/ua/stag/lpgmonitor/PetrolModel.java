package ua.stag.lpgmonitor;

/** Provisional MPI estimate, not an ECU fuel-volume measurement.
 * Reference assumptions: 230 cc/min at 3 bar, one injection per 720 degrees,
 * raw pulse scale 0.005 ms/tick (not yet independently verified), dead time
 * 0.8 ms. User calibration scales both instantaneous and accumulated values.
 * Only confirmed petrol mode is counted; mixed-fuel enrichment is unmeasured.
 */
final class PetrolModel {
 static final double FLOW_CC_MIN=230.0,PULSE_MS=0.005,DEAD_MS=0.8;
 static double multiplier(double k){return Double.isFinite(k)&&k>=0.1&&k<=10?k:1.0;}
 static double referenceLph(Decoder.Sample s){
  if(s.mode==10)return 0;
  if(s.mode!=1||s.rpm<0||s.rpm>9000)return Double.NaN;
  if(s.rpm==0)return 0;
  double sumMs=0;
  for(long pulse:s.petrol){
   double ms=pulse*PULSE_MS;
   if(ms>100)return Double.NaN;
   sumMs+=Math.max(0,ms-DEAD_MS);
  }
  // cc/min * (rpm/2 injections/min * open ms / 60000 ms/min)
  // * 60 min/h / 1000 cc/L, summed for all four cylinders.
  return FLOW_CC_MIN*s.rpm*sumMs/2000000.0;
 }
 static double gasRate(Decoder.Sample s){
  return s.mode==1?0:s.mode==10?FuelModel.rate(s):Double.NaN;
 }
}
