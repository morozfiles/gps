package ua.stag.lpgmonitor;
import java.io.*;
import java.util.Arrays;

/** Incremental bounded STAG framing. No assumptions about read() boundaries. */
final class StagFrames {
 private final byte[] pending=new byte[4096];
 private int n;
 int rejected;
 interface Sink {void frame(byte[] bytes)throws IOException;}
 void feed(int b,Sink sink)throws IOException{
  if(n>=pending.length){discard(1);rejected++;}
  pending[n++]=(byte)b;
  for(;;){
   while(n>0&&(pending[0]&255)!=0x6f)discard(1);
   if(n<2)return;
   if(pending[1]!=0){discard(1);continue;}
   if(n<4)return;
   int len=((pending[2]&255)<<8)+(pending[3]&255)+4;
   if(len<6||len>4096){discard(1);rejected++;continue;}
   if(n<len)return;
   int sum=0;for(int i=0;i<len-1;i++)sum+=pending[i]&255;
   if((sum&255)!=(pending[len-1]&255)){discard(1);rejected++;continue;}
   byte[] f=Arrays.copyOf(pending,len);discard(len);sink.frame(f);
  }
 }
 private void discard(int k){System.arraycopy(pending,k,pending,0,n-k);n-=k;}
 static String hex(byte[] b){final char[] h="0123456789ABCDEF".toCharArray(),s=new char[b.length*2];for(int i=0;i<b.length;i++){int x=b[i]&255;s[i*2]=h[x>>>4];s[i*2+1]=h[x&15];}return new String(s);}
}
