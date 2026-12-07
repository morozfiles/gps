package ua.stag.lpgmonitor;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
public final class DecoderTest {
 public static void main(String[] args)throws Exception{
 String log=new String(Files.readAllBytes(Paths.get(args[0])),StandardCharsets.UTF_8);
 Decoder.Report report=Decoder.parse(log);
 if(report.samples.size()!=48||report.rejected!=0)throw new AssertionError("frame count/checksum");
 for(int i=0;i<48;i++){Decoder.Sample s=report.samples.get(i);boolean gas=i<16||i>=32;if(s.mode!=(gas?10:1))throw new AssertionError("mode");for(long v:s.gas)if(gas?v<=0:v!=0)throw new AssertionError("injectors");}
 if(Decoder.parse(log.split("STAG_CYCLE 2")[0]).counterDelta()!=291)throw new AssertionError("counter");
 if(Math.abs(Decoder.average(36,350)-10.285714285714286)>1e-8)throw new AssertionError("average");
 String frame=Decoder.FRAME.matcher(log).find()?log.substring(log.indexOf("hex=")+4,log.indexOf("hex=")+222):"";
 try{Decoder.frame(frame.substring(0,216)+(frame.endsWith("00")?"01":"00"));throw new AssertionError("bad checksum accepted");}catch(IllegalArgumentException expected){}
 System.out.println("PASS: 48 captured frames, modes, injectors, counter, checksum rejection, fuel average");
 }
}
