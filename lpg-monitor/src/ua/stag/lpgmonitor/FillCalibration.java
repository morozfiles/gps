package ua.stag.lpgmonitor;
/** Calibrate reference LPG litres since the explicit counter reset.
 * The 48-hour display window is intentionally not a calibration denominator.
 * Both displayed means use the user's same actual LPG-only distance.
 */
final class FillCalibration {
 static final class Result {
  final double actualMean,estimatedMean,estimatedLitres,multiplier,coefficient;
  Result(double actualMean,double estimatedMean,double estimatedLitres,double multiplier,double coefficient){
   this.actualMean=actualMean;this.estimatedMean=estimatedMean;this.estimatedLitres=estimatedLitres;
   this.multiplier=multiplier;this.coefficient=coefficient;
  }
 }
 static Result calculate(double km,double litres,double reference,double current){
  if(!Double.isFinite(km)||km<=0||km>100000||!Double.isFinite(litres)||litres<=0||litres>10000)
   throw new IllegalArgumentException("Проверь пробег на газу и заправленные литры");
  if(!Double.isFinite(reference)||reference<=0)
   throw new IllegalArgumentException("Нет учтённых литров газа. Сначала проедь на газу после сброса.");
  current=FuelModel.effectiveCoefficient(current);
  double estimated=FuelTotals.gasLitres(reference,current);
  double actualMean=Decoder.average(litres,km),estimatedMean=Decoder.average(estimated,km);
  double ratio=actualMean/estimatedMean;
  // Compute from the uncalibrated reference to make a repeat idempotent.
  double coefficient=FuelModel.DEFAULT_COEFFICIENT*(litres/reference);
  if(!Double.isFinite(ratio)||!FuelModel.calibrated(coefficient)||
    !Double.isFinite(actualMean)||!Double.isFinite(estimatedMean))
   throw new IllegalArgumentException("Некорректные данные калибровки");
  if(ratio<0.25||ratio>4)
   throw new IllegalArgumentException("Поправка слишком велика. Проверь, что пробег и литры относятся к одному периоду после сброса.");
  return new Result(actualMean,estimatedMean,estimated,ratio,coefficient);
 }
}
