package ua.stag.lpgmonitor;
import java.util.*;
public final class IscDiagnosticPlanTest {
 private static void check(boolean good,String message){if(!good)throw new AssertionError(message);}
 private static String reply(int x){return String.format(Locale.ROOT,"486B00E0%02X%02X",x,(0x93+x)&255);}
 private static String response(String cmd,int rpm,int speed,int temp,int flags,int pos,int target){
  switch(cmd){
   case "A02F":return reply(speed);
   case "A021":return reply(rpm);
   case "A010":return reply(temp);
   case "A022":return reply(flags);
   case "A016":return reply(pos);
   case "A025":return reply(target);
   case "A008":return reply(0x8d);
   case "A00A":return reply(0x93);
   case "010C":return "410C0BB8";
   case "0100":return "4100BE3EA813";
   default:check(cmd.startsWith("AT"),"Unexpected/unsafe ECU command "+cmd);return "OK";
  }
 }
 private static FuelDiagnosticPlan run(String mode,int rpm,int speed,int temp,String stag){
  FuelDiagnosticPlan p=new FuelDiagnosticPlan(mode);long now=0;int i=0;
  while(!p.done()&&i++<3000){
   String cmd=p.command();check(cmd!=null,"Missing command");
   check(cmd.startsWith("AT")||cmd.equals("010C")||cmd.equals("0100")||Arrays.asList("A02F","A021","A010","A022","A016","A025","A008","A00A").contains(cmd),"Unexpected command "+cmd);
   p.accept(cmd,response(cmd,rpm,speed,temp,i<25?0x20:0,29,29),now,stag);
   now+=500+p.nextDelayMillis();
  }
  check(p.done(),"Not finished:"+mode);
  return p;
 }
 public static void main(String[] args){
  FuelDiagnosticPlan p=run(IscDiagnosticPlan.LEARN,24,0,131,"STAG age=400ms БЕНЗИН • 750");
  check(p.failure().isEmpty()&&p.summary().contains("10 минут")&&p.summary().contains("не подтверждён"),"Learning completion");
  check(p.report().contains("Адаптации")&&p.report().contains("A025"),"report");
  check(run(IscDiagnosticPlan.KEY,0,0,110,"STAG no fresh sample").failure().isEmpty(),"Key on");
  check(run(IscDiagnosticPlan.LOAD,24,0,131,"").summary().contains("Средние шаги"),"Load");
  check(run(IscDiagnosticPlan.IDLE,24,2,131,"").failure().contains("месте"),"Motion");
  check(run(IscDiagnosticPlan.IDLE,0,0,131,"").failure().contains("холостом"),"Stall");
  check(run(IscDiagnosticPlan.IDLE,24,0,90,"").failure().contains("Температура"),"Coolant");
  check(run(IscDiagnosticPlan.IDLE,24,0,131,"STAG age=100ms ГАЗ • 750").failure().contains("газ"),"Gas");
  p=new FuelDiagnosticPlan(IscDiagnosticPlan.KEY);int n=0;
  while(!p.done()&&n++<100){String cmd=p.command();p.accept(cmd,cmd.startsWith("A0")?"NO DATA":"OK",n*500L,"");}
  check(p.done()&&!p.failure().isEmpty(),"No response failure");
  System.out.println("IscDiagnosticPlanTest OK");
 }
}
