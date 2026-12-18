package ua.stag.lpgmonitor;
import java.util.*;
import java.util.regex.*;

/** Fixed read-only requests. No writes, DTC clearing, actuator or arbitrary MUT scan. */
final class FuelDiagnosticPlan {
 static final String[] OBD={"0100","0120","0140","0160","0103","0104","0105","0106","0107","010A","010B","010C","010D","010F","0110","0111","0114","0115","0122","0123","0133","0142","0144","0151","0152","0159","015E"};
 static final String[] MUT={"21","29","2A","1A","2C","38","11","12","13","14","15","16","17","0C","0D","0E","0F","2F","3C"};
 // Mitsubishi enhanced mode A0 over an already-open ISO 9141-2 session.
 // Only known read-only IDs; no range scanning.  A0 returns E0 + one data byte.
 static final String[] A0={"04","06","21","29","2A","14","17","1A","2C","31","3A","07","0C","0D","0E","0F","2F","3C","38"};
 private final String[] protocols={"3","4","5","0"};
 private final ArrayDeque<String> queue=new ArrayDeque<>();
 private final StringBuilder report=new StringBuilder("FUEL DIAGNOSTIC OBD-II + MUT-II\nMUT meanings/scales are ECU-dependent; raw replies retained.\n");
 private int index;private boolean mut,a0,a0Repeated,done,obdFound;private int obdResponses,mutResponses,a0Responses;private int prevIpwHigh=-1;private long prevIpwAt;
 private String stage="OBD-II ISO/KWP";
 FuelDiagnosticPlan(){setupObd();}
 private void setupObd(){queue.clear();Collections.addAll(queue,ElmSpeedProtocol.SETUP);
  queue.add("ATSP"+protocols[index]);queue.add("0100");queue.add("010C");
  stage="OBD-II ATSP"+protocols[index];}
 private void setupA0(){a0=true;queue.clear();queue.add("ATH1");queue.add("ATAL");
  for(String id:A0)queue.add("A0"+id);
  // Repeat the fuel-related reads with STAG snapshots at multiple engine loads.
  // Repeated sampling is appended only after the initial probes succeed.
  stage="MUT-II A0/OBD";
 }
 private void setupMut(){a0=false;mut=true;queue.clear();Collections.addAll(queue,ElmSpeedProtocol.SETUP);
  Collections.addAll(queue,ElmSpeedProtocol.MUT);Collections.addAll(queue,MUT);
  Collections.addAll(queue,"21","29","2A","1A","2C","38","21","29","2A");stage="MUT-II raw";}
 String command(){return done?null:queue.peek();}
 String stage(){return stage;}
 boolean done(){return done;}
 static String responseHex(String raw,String command,String prefix,int bytes){
  for(String line:raw.toUpperCase(Locale.ROOT).split("[\\r\\n]+")){
   String hex=line.replaceAll("\\s+","");
   if(hex.equals(command)||!hex.matches("[0-9A-F]+"))continue;
   if(hex.startsWith(prefix)&&hex.length()>=prefix.length()+2*bytes)
    return hex.substring(prefix.length());
  }return "";
 }
 static String decodeObd(String cmd,String raw){
  if(!cmd.startsWith("01"))return "";
  int pid=Integer.parseInt(cmd.substring(2),16);
  int n=(pid==0||pid==32||pid==64||pid==96)?4:
   (pid==12||pid==16||pid==34||pid==35||pid==66||pid==68||pid==89||pid==94)?2:1;
  String h=responseHex(raw,cmd,"41"+cmd.substring(2),n);
  if(h.isEmpty())return "";
  int a=Integer.parseInt(h.substring(0,2),16),b=h.length()>=4?Integer.parseInt(h.substring(2,4),16):0;
  double ab=a*256+b;
  switch(pid){
   case 5:case 15:return (a-40)+" C";
   case 6:case 7:return fmt((a-128)*100.0/128)+" %";
   case 10:return (a*3)+" kPa";
   case 11:case 51:return a+" kPa";
   case 12:return fmt(ab/4)+" rpm";
   case 13:return a+" km/h";
   case 16:return fmt(ab/100)+" g/s";
   case 66:return fmt(ab/1000)+" V";
   case 68:return fmt(ab/32768)+" equivalence ratio";
   case 94:return fmt(ab/20)+" L/h";
   case 4:case 17:return fmt(a*100.0/255)+" %";
   default:return "data="+h;
  }
 }
 // Exact reply shape documented by the supplied Car Scanner exchange.
 // Accept the headerless variant as well, but reject echoes, errors, extra bytes,
 // and frames with an invalid ISO 9141 additive checksum.
 static int parseA0(String cmd,String raw){
  if(!cmd.matches("A0[0-9A-F]{2}"))return -1;
  int result=-1;
  for(String line:raw.toUpperCase(Locale.ROOT).replace("\u0000","").split("[\\r\\n]+")){
   String hex=line.replaceAll("\\s+","").replace(">","");
   int value=-1;
   if(hex.matches("E0[0-9A-F]{2}"))value=Integer.parseInt(hex.substring(2),16);
   else if(hex.matches("486B00E0[0-9A-F]{4}")){
    int sum=0;for(int i=0;i<10;i+=2)sum+=Integer.parseInt(hex.substring(i,i+2),16);
    if((sum&255)==Integer.parseInt(hex.substring(10),16))value=Integer.parseInt(hex.substring(8,10),16);
   }
   if(value>=0){if(result>=0&&result!=value)return -1;result=value;}
  }
  return result;
 }
 static String fmt(double v){return String.format(Locale.ROOT,"%.3f",v);}
 void accept(String cmd,String raw,long elapsed,String stag){
  if(done||!cmd.equals(queue.peek()))return;
  queue.remove();
  String decoded="";
  if(a0){
   int value=parseA0(cmd,raw);
   if(value>=0){a0Responses++;mutResponses++;decoded="raw_byte="+value;
    if(cmd.equals("A029")){prevIpwHigh=value;prevIpwAt=elapsed;decoded+=" candidate_ipw_ms="+fmt(value*.256);}
    if(cmd.equals("A02A")&&prevIpwHigh>=0&&elapsed-prevIpwAt>=0&&elapsed-prevIpwAt<=4000)
     decoded+=" candidate_ipw_2byte_ms="+fmt((256*prevIpwHigh+value)/1000.0);
    if(cmd.equals("A021"))decoded+=" candidate_rpm="+fmt(value*31.25);
   }else if(cmd.equals("A029"))prevIpwHigh=-1;
  }else if(!mut){
   decoded=decodeObd(cmd,raw);
   if(!decoded.isEmpty()){obdResponses++;if(cmd.equals("0100")||cmd.equals("010C"))obdFound=true;}
  }else if(cmd.length()==2){
   String h=responseHex(raw,cmd,cmd,1);
   if(!h.isEmpty()){mutResponses++;decoded="raw_byte="+Integer.parseInt(h.substring(0,2),16);
    if(cmd.equals("29"))decoded+=" candidate_ipw_ms="+fmt(Integer.parseInt(h.substring(0,2),16)*.256);
    if(cmd.equals("21"))decoded+=" candidate_rpm="+fmt(Integer.parseInt(h.substring(0,2),16)*31.25);
   }
  }
  report.append(elapsed).append(" ").append(stage).append(" ").append(cmd).append(" => ").append(raw.replace('\r',' ').replace('\n',' ')).append(" | ").append(decoded).append(" | ").append(stag).append('\n');
  // Do not keep retrying each raw PID after the slow-init failed.
  if(mut&&cmd.equals("ATSI")&&(raw.toUpperCase(Locale.ROOT).contains("ERROR")||!raw.toUpperCase(Locale.ROOT).contains("OK"))){
   queue.clear();done=true;return;
  }
  if(queue.isEmpty()){
   if(a0){
    if(a0Responses==0){setupMut();return;}
    if(!a0Repeated){a0Repeated=true;for(int i=0;i<8;i++)Collections.addAll(queue,"A029","A02A","A021","A014","A01A");}
    else done=true;
    return;
   }
   if(mut){done=true;return;}
   if(stage.startsWith("OBD-II ATSP")){
    if(obdFound){stage="OBD-II параметры ATSP"+protocols[index];Collections.addAll(queue,OBD);Collections.addAll(queue,"010C","0110","0144","015E","010C","0110","015E");}
    else if(++index<protocols.length)setupObd();else setupMut();
   }else setupA0();
  }
 }
 String report(){return report.toString()+"\nOBD valid replies="+obdResponses+"; MUT valid replies="+mutResponses+"; MUT A0 valid replies="+a0Responses+"; complete="+done+"\n";}
}
