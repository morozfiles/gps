package ua.stag.lpgmonitor;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
public final class FuelModelTest{
 static void eq(double a,double b){if(!Double.isFinite(a)||Math.abs(a-b)>Math.max(1e-8,Math.abs(b)*1e-10))throw new AssertionError(a+" != "+b);}
 public static void main(String[] args)throws Exception{
 String log=new String(Files.readAllBytes(Paths.get(args[0])),StandardCharsets.UTF_8);
 Decoder.Report r=Decoder.parse(log);Decoder.Sample gas=r.samples.get(0),petrol=r.samples.get(16);
 double rate=FuelModel.rate(gas);
 if(!(rate>0))throw new AssertionError("gas rate");
 eq(FuelModel.rate(petrol),0);
 FuelModel.Accumulator a=new FuelModel.Accumulator();
 a.add(gas,100);a.add(gas,101);a.add(gas,102);a.add(gas,112);a.add(gas,113);a.add(petrol,114);a.add(petrol,115);
 eq(a.total.exposure,rate*3);eq(a.total.seconds,4);eq(a.total.gasSeconds,3);eq(a.total.gapSeconds,11);
 double c=FuelModel.calibrate(1.5,rate);
 eq(FuelModel.lph(c,rate),1.5);eq(a.total.litres(c),4.5/3600);
 if(!Double.isNaN(a.total.litres(0)))throw new AssertionError("uncalibrated");
 java.util.regex.Matcher m=Decoder.FRAME.matcher(log);if(!m.find())throw new AssertionError();
 String frame=m.group(0);FuelModel.Total t=FuelModel.fromLog("LIVE_OK 1 uptime=10.5\n"+frame+"\nLIVE_OK 2 uptime=11.5\n"+frame);
 eq(t.seconds,1);eq(t.exposure,rate);
 if(FuelModel.fromLog(frame+"\n"+frame).seconds!=0)throw new AssertionError("invented time");
 System.out.println("PASS: timed integration, stale gap rejection, mode change, fuel calibration, uncalibrated and untimed data");
 }
}