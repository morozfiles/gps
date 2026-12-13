package ua.stag.lpgmonitor;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
public final class StreamTripTest{
 static void eq(double a,double b){if(!Double.isFinite(a)||Math.abs(a-b)>1e-8)throw new AssertionError(a+" != "+b);}
 public static void main(String[] args)throws Exception{
 String log=new String(Files.readAllBytes(Paths.get(args[0])),StandardCharsets.UTF_8);
 java.util.regex.Matcher m=Decoder.FRAME.matcher(log);
 StagFrames decoder=new StagFrames();List<byte[]> packets=new ArrayList<>();int expected=0;
 decoder.feed(255,packets::add);decoder.feed(0x6f,packets::add);decoder.feed(0x6f,packets::add);
 while(m.find()){
  String hex=m.group(1);
  if(expected==0){byte[] bad=new byte[109];for(int i=0;i<109;i++)bad[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);bad[108]^=1;for(byte b:bad)decoder.feed(b&255,packets::add);}
  for(int i=0;i<hex.length();i+=2)decoder.feed(Integer.parseInt(hex.substring(i,i+2),16),packets::add);
  expected++;
 }
 if(expected!=48||packets.size()!=48||decoder.rejected<1)throw new AssertionError("stream "+packets.size());
 for(byte[] p:packets)Decoder.frame(StagFrames.hex(p));
 TripFuel t=new TripFuel();
 t.add(1,100,10,100,0,true);t.add(2,100,10,120,0,true);t.add(3,100,10,140,0,true);
 t.add(4,100,10,160,1,true);t.add(5,100,10,180,1,true);t.add(10,100,10,280,1,true);t.add(11,100,10,300,1,true);
 eq(t.exposure,400);eq(t.metres,80);eq(t.uncovered,6);
 if(!Double.isNaN(t.average(0.001)))throw new AssertionError("short trip");
 t.add(12,100,10,320,1,true);eq(t.average(0.001),500);
 // Main trip average already integrates fuel while the odometer is stationary.
 TripFuel idle=new TripFuel();idle.add(1,100,10,0,0,true);idle.add(4,100,10,100,0,true);
 double before=idle.average(0.001);idle.add(7,100,10,100,0,true);
 eq(idle.average(0.001),before*2);
 System.out.println("PASS: 48 real fragmented frames, corrupted checksum, paired trip intervals, gap handling, idle fuel");
 }
}