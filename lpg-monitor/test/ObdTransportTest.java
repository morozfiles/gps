package ua.stag.lpgmonitor;
public final class ObdTransportTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  check(ObdTransport.classic(0)&&ObdTransport.classic(1)&&ObdTransport.classic(3)&&!ObdTransport.classic(2));
  check(ObdTransport.le(2)&&ObdTransport.le(3)&&!ObdTransport.le(1));
  check(!ObdTransport.key("AA","BLE").equals(ObdTransport.key("AA","SPP")));
  check(ObdTransport.normalize(null).equals("BLE"));
  check(ObdTransport.preferred("Android-Vlink")&&ObdTransport.preferred("iOS-Vlink"));
  System.out.println("PASS: Classic/LE/dual, independent transport keys, old preferences, Vlink names");
 }
}
