package ua.stag.lpgmonitor;
import java.util.*;
import java.util.regex.*;
final class Decoder {
 static final Pattern FRAME=Pattern.compile("^FRAME cmd=94 len=109 CHECKSUM_OK hex=([0-9A-Fa-f]{218})$",Pattern.MULTILINE);
 static long u(byte[] f,int o,int n){long v=0;for(int i=0;i<n;i++)v=(v<<8)|(f[o+i]&255);return v;}
 static final class Sample {
  final int rpm,mode; final long gcInstant; final long[] petrol=new long[4],gas=new long[4],counters=new long[3];
  Sample(byte[] f){gcInstant=(int)u(f,101,4);rpm=(int)u(f,16,2);mode=(int)u(f,21,1);for(int i=0;i<4;i++){petrol[i]=u(f,26+i*4,4);gas[i]=u(f,58+i*4,4);}for(int i=0;i<3;i++)counters[i]=u(f,89+i*4,4);}
 }
 static Sample frame(String hex){
  if(hex.length()!=218)throw new IllegalArgumentException("Длина кадра");
  byte[] f=new byte[109];int sum=0;
  for(int i=0;i<f.length;i++){f[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);if(i<108)sum+=f[i]&255;}
  if((sum&255)!=(f[108]&255)||u(f,0,2)!=0x6f00||u(f,2,2)!=105||u(f,4,1)!=0x94)throw new IllegalArgumentException("Контрольная сумма или формат");
  return new Sample(f);
 }
 static final class Report {
  final List<Sample> samples=new ArrayList<>();int rejected;
  long counterDelta(){if(samples.size()<2)return -1;Sample a=samples.get(0),b=samples.get(samples.size()-1);long d=b.counters[0]-a.counters[0];if(d<0)return -1;for(int i=1;i<3;i++)if(b.counters[i]-a.counters[i]!=d)return -1;for(int j=1;j<samples.size();j++)for(int i=0;i<3;i++)if(samples.get(j).counters[i]<samples.get(j-1).counters[i])return -1;return d;}
 }
 static Report parse(String log){
  Report r=new Report();Matcher m=FRAME.matcher(log.replace("\r",""));
  while(m.find()){if(r.samples.size()>=20000)throw new IllegalArgumentException("Слишком много кадров");try{r.samples.add(frame(m.group(1)));}catch(IllegalArgumentException e){r.rejected++;}}
  return r;
 }
 static double average(double litres,double km){if(!Double.isFinite(litres)||!Double.isFinite(km)||litres<0||km<=0)throw new IllegalArgumentException("Введите корректные литры и пробег");return litres*100/km;}
}
