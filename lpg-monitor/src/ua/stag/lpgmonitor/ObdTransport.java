package ua.stag.lpgmonitor;
/** Android BluetoothDevice type constants: unknown=0, classic=1, LE=2, dual=3. */
final class ObdTransport {
 static final String BLE="BLE",SPP="SPP";
 static boolean classic(int type){return type==0||type==1||type==3;}
 static boolean le(int type){return type==2||type==3;}
 static String normalize(String transport){return SPP.equals(transport)?SPP:BLE;}
 static String key(String address,String transport){return normalize(transport)+"|"+address;}
 static boolean preferred(String name){String n=name.toLowerCase(java.util.Locale.ROOT);return n.contains("vgate")||n.contains("icar")||n.contains("obd")||n.contains("elm327")||n.contains("vlink");}
}
