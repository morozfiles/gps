package ua.stag.lpgmonitor;

/** Wall time is never accepted as a time reference. */
final class ClockPolicy {
 static final long MIN=1577836800000L,MAX=4102444800000L;
 static final long MAX_ANCHOR_AGE=7L*24*60*60*1000;
 static final long TOLERANCE_MS=2000, CHECK_MS=3000;
 static boolean plausible(long t){return t>=MIN&&t<MAX;}
 static long estimate(int boot,int savedBoot,long now,long anchorAt,long epoch){
  if(boot<0||boot!=savedBoot||anchorAt<0||now<anchorAt||now-anchorAt>MAX_ANCHOR_AGE||!plausible(epoch))return -1;
  long value=epoch+(now-anchorAt);return plausible(value)?value:-1;
 }
 static boolean needsCorrection(long wall,long trusted){return plausible(trusted)&&(!plausible(wall)||Math.abs(wall-trusted)>TOLERANCE_MS);}
 static boolean ukraineZone(String zone){return "Europe/Kyiv".equals(zone)||"Europe/Kiev".equals(zone);}
 static boolean safeZone(String zone){return zone!=null&&zone.length()<=80&&zone.matches("[A-Za-z0-9_+./-]+")&&!zone.contains("..");}
}
