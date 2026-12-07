package ua.stag.lpgmonitor;
public final class ObdDistanceTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  ObdDistance t=new ObdDistance();
  t.accept("a",true,100,0);t.accept("a",true,125,0);check(t.distance==25&&t.gaps==0);
  t.accept("a",true,130,1);check(t.distance==30&&t.gaps==1);
  t.lost();t.lost();check(t.gaps==2);
  t.accept("a",true,180,2);t.accept("a",true,190,2);check(t.distance==40);
  t.accept("b",true,2,0);check(t.distance==40&&t.gaps==3);
  ObdDistance start=new ObdDistance();start.lost();start.lost();start.accept("x",true,5,0);check(start.gaps==1&&start.distance==0);
  System.out.println("PASS: OBD delta, outage, epoch and discontinuity handling");
 }
}