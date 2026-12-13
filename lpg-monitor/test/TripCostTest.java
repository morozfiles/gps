package ua.stag.lpgmonitor;
public final class TripCostTest{
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void eq(double a,double b){if(!Double.isFinite(a)||Math.abs(a-b)>1e-7)throw new AssertionError(a+" != "+b);}
 public static void main(String[] args){
  double[] prices=KloPriceParser.parse("<div>Euro 95</div><b>79,70 грн</b><div>А-95</div><span>75,20грн</span><div>Газ</div><b>59,40&nbsp;грн</b>");
  check(prices!=null);eq(prices[0],59.4);eq(prices[1],75.2);
  check(KloPriceParser.parse("Euro 95 79,70 грн Газ 59,40 грн")==null);
  check(KloPriceParser.parse("А-95 75,20 грн Газ 59,40 грн Газ 60,40 грн")==null);
  TripCost t=new TripCost();
  for(long at=1000;at<=3601000;at+=1000)t.accept(at,800,1,0,1.2,59.4,75.2);
  eq(t.petrol,1.2);
  for(long at=3602000;at<=7202000;at+=1000)t.accept(at,1800,10,8,0,60,80);
  eq(t.gas,8);eq(TripCost.cost(t.started,t.gas,t.petrol,t.gasPrice,t.petrolPrice),565.44);
  t.accept(7203000,0,1,0,0,60,80);check(!t.running);eq(t.gas,8);
  t.accept(7204000,800,1,0,1.2,60,80);check(t.running);eq(t.gas,0);eq(t.petrol,0);eq(t.petrolPrice,80);
  t.accept(7205000,800,1,0,1.2,60,80);double before=t.petrol;
  t.gap();t.accept(9000000,800,1,0,1.2,60,80);eq(t.petrol,before);check(t.partial);
  t.finish();check(!t.running);
  check(TripCost.display(Double.NaN).equals("— грн"));
  check(TripCost.overlay("12.4 л/100 км",false,85).equals("12.4 л/100 км"));
  check(TripCost.overlay("12.4 л/100 км",true,85).equals("12.4 л/100 км    ≈85 грн"));
  check(TripCost.overlay("1.2 л/ч",false,85).equals("1.2 л/ч"));
  check(TripCost.overlay("1.2 л/ч",true,Double.NaN).equals("1.2 л/ч    — грн"));
  System.out.println("PASS: KLO labels, independent engine-cycle totals, idle fuel, price snapshot, restart and gaps");
 }
}
