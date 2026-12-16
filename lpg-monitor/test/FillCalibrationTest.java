package ua.stag.lpgmonitor;
public final class FillCalibrationTest {
 static void eq(double a,double b){if(!Double.isFinite(a)||Math.abs(a-b)>1e-8)throw new AssertionError(a+" != "+b);}
 static void invalid(double k,double l,double ref,double c){
  try{FillCalibration.calculate(k,l,ref,c);throw new AssertionError("accepted invalid inputs");}
  catch(IllegalArgumentException expected){}
 }
 public static void main(String[] args){
  double def=FuelModel.DEFAULT_COEFFICIENT;
  FillCalibration.Result r=FillCalibration.calculate(200,20,25,def);
  eq(r.actualMean,10);eq(r.estimatedMean,12.5);eq(r.estimatedLitres,25);
  eq(r.multiplier,.8);eq(r.coefficient,def*.8);
  eq(FuelTotals.gasLitres(25,r.coefficient),20);
  FillCalibration.Result again=FillCalibration.calculate(200,20,25,r.coefficient);
  eq(again.multiplier,1);eq(again.coefficient,r.coefficient);
  FillCalibration.Result previous=FillCalibration.calculate(200,20,25,def*1.2);
  eq(previous.estimatedLitres,30);eq(previous.coefficient,r.coefficient);
  invalid(0,20,25,def);invalid(200,0,25,def);invalid(200,20,0,def);
  invalid(200,20,Double.NaN,def);invalid(200,1000,1,def);
  System.out.println("PASS: fill calibration uses matching reset volume, actual gas distance, existing coefficient, idempotence and invalid-input guards");
 }
}
