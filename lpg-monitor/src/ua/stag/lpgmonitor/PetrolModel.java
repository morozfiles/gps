package ua.stag.lpgmonitor;

/** Provisional MPI estimate, not an ECU fuel-volume measurement.
 * MD319791/CDH210 catalog rating: 230 cc/min at 300 kPa.
 * Space Star MPI workshop manual 13B-68: 324-343 kPa vacuum-reference
 * disconnected. Nominal differential estimated at midpoint 333.5 kPa.
 * Keep historical reference litres at 300 kPa; apply profile once on read.
 * One injection per 720 degrees,
 * raw pulse scale 0.005 ms/tick (not yet independently verified), dead time
 * 0.30 ms near 14 V, provisional. Retain 0.8 ms when cranking. User calibration scales both instantaneous and accumulated values.
 * Unknown warm-up modes can be inferred only from consistent petrol-only
 * injector evidence; mixed-fuel enrichment is unmeasured.
 */
final class PetrolModel {
 static final double FLOW_CC_MIN=230.0,PULSE_MS=0.005,DEAD_MS=0.30;
 static final double RATED_KPA=300.0,NOMINAL_KPA=333.5;
 static final double PROFILE_FACTOR=Math.sqrt(NOMINAL_KPA/RATED_KPA);
 static double multiplier(double k){return Double.isFinite(k)&&k>=0.1&&k<=10?k:1.0;}
 // Preserve a previously explicit non-unity manual calibration. A missing
 // or original unity setting uses the MD319791 nominal pressure profile.
 static double configuredMultiplier(double saved){return Double.isFinite(saved)&&saved>=0.1&&saved<=10&&saved!=1.0?saved:PROFILE_FACTOR;}
 // Preserve the known modes. In particular, petrol pulse commands can
 // remain present during LPG operation, so they alone do not prove petrol use.
 static int effectiveMode(Decoder.Sample s){
  if(s.mode==1||s.mode==10)return s.mode;
  if(s.rpm<=0||s.rpm>9000||s.gcInstant!=0)return 0;
  for(long pulse:s.gas)if(pulse!=0)return 0;
  boolean injecting=false;
  for(long pulse:s.petrol){
   double ms=pulse*PULSE_MS;
   if(ms>100)return 0;
   if(ms>0.8)injecting=true;
  }
  return injecting?1:0;
 }
 static double referenceLph(Decoder.Sample s){
  int mode=effectiveMode(s);
  if(mode==10)return 0;
  if(mode!=1||s.rpm<0||s.rpm>9000)return Double.NaN;
  if(s.rpm==0)return 0;
  double sumMs=0;
  for(long pulse:s.petrol){
   double ms=pulse*PULSE_MS;
   if(ms>100)return Double.NaN;
   sumMs+=Math.max(0,ms-(s.rpm<500?0.8:DEAD_MS));
  }
  // cc/min * (rpm/2 injections/min * open ms / 60000 ms/min)
  // * 60 min/h / 1000 cc/L, summed for all four cylinders.
  return FLOW_CC_MIN*s.rpm*sumMs/2000000.0;
 }
 static double gasRate(Decoder.Sample s){
  int mode=effectiveMode(s);
  return mode==1?0:mode==10?FuelModel.rate(s):Double.NaN;
 }
}
