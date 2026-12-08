package ua.stag.lpgmonitor;
import java.util.*;
import java.util.regex.*;

/** Navigator-compatible ELM initialization and K-Line selection. Read-only speed requests. */
final class ElmSpeedProtocol {
 static final String[] SETUP={"ATZ","ATE0","ATL0","ATS0","ATH0","ATAT1","ATST96"};
 static final String[] MUT={"ATSP3","ATAL","ATKW0","ATIIA01","ATIB15","ATSI"};
 static final long COMMAND_TIMEOUT=7000L,POLL_INTERVAL=900L;
 private final ArrayList<String> protocols=new ArrayList<>(Arrays.asList("3","4","5","0"));
 private int setup,index,mutStep,miss;private boolean configured,mut,exhausted;
 String detail="Инициализация ELM327",working="";
 ElmSpeedProtocol(String preferred){
  if(protocols.remove(preferred))protocols.add(0,preferred);
  else if("MUT".equals(preferred))mut=true;
 }
 String command(){
  if(exhausted)return null;
  if(setup<SETUP.length)return SETUP[setup];
  if(mut)return mutStep<MUT.length?MUT[mutStep]:"2F";
  return configured?"010D":"ATSP"+protocols.get(index);
 }
 String label(){if(mut)return "MUT-II 0x2F";switch(protocols.get(index)){case "3":return "ISO 9141-2";case "4":return "KWP2000 5-baud";case "5":return "KWP2000 fast";default:return "Auto OBD2";}}
 boolean exhausted(){return exhausted;}
 private static boolean error(String s){return s.contains("TIMEOUT")||s.contains("ERROR")||s.contains("UNABLE")||s.contains("NO DATA")||s.contains("STOPPED")||s.trim().equals("?");}
 static double parseObd(String raw){
  String s=raw.toUpperCase(Locale.ROOT).replace("\u0000","");
  if(error(s))return Double.NaN;
  // Same 41 0D response as the navigator, accepting spaced and compact ELM output.
  String hex=s.replaceAll("[^0-9A-F]","");
  Matcher m=Pattern.compile("410D([0-9A-F]{2})").matcher(hex);
  return m.find()?bounded(Integer.parseInt(m.group(1),16)):Double.NaN;
 }
 static double parseMut(String raw){
  String s=raw.toUpperCase(Locale.ROOT).replace('\r',' ').replace('\n',' ').replace("\u0000","");
  if(error(s)||s.contains("BUS INIT"))return Double.NaN;
  Matcher m=Pattern.compile("(?<![0-9A-F])2F[ :]*([0-9A-F]{2})(?![0-9A-F])").matcher(s);
  return m.find()?bounded(Integer.parseInt(m.group(1),16)*2):Double.NaN;
 }
 private static double bounded(double v){return v>=0&&v<=180?v:Double.NaN;}
 private void next(String reason){
  miss=0;configured=false;
  if(!mut&&index<protocols.size()-1){index++;detail=reason+"; пробую "+label();}
  else if(!mut){mut=true;mutStep=0;setup=0;detail=reason+"; пробую MUT-II";}
  else if(working.isEmpty()){exhausted=true;detail=reason+"; скорость недоступна";}
  else {exhausted=true;detail=reason+"; повтор подключения";}
 }
 double accept(String cmd,String raw){
  if(cmd==null||!cmd.equals(command()))return Double.NaN;
  String upper=raw.toUpperCase(Locale.ROOT).replace("\u0000","");
  String summary=upper.replace('\r',' ').replace('\n',' ').trim();
  if(summary.length()>80)summary=summary.substring(summary.length()-80);
  boolean failed=error(upper);
  if(setup<SETUP.length){setup++;detail="ELM327: "+cmd+" → "+summary;return Double.NaN;}
  if(mut&&mutStep<MUT.length){
   if(failed)next("MUT: "+cmd+" → "+summary);
   else {mutStep++;detail="MUT: "+cmd+" принят";}
   return Double.NaN;
  }
  if(!mut&&!configured){
   if(failed)next("ELM не принял "+cmd);
   else {configured=true;detail=label()+": проверяю PID 010D";}
   return Double.NaN;
  }
  double v=mut?parseMut(raw):parseObd(raw);
  if(Double.isFinite(v)){
   miss=0;working=mut?"MUT":protocols.get(index);
   detail=label()+" • "+cmd+" • "+(int)v+" км/ч";
  }else {
   miss++;detail=label()+": нет скорости ("+miss+"/3), "+summary;
   if(miss>=3)next(detail);
  }
  return v;
 }
}
