package ua.stag.lpgmonitor;
import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.*;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ReplacementSpan;
import android.util.TypedValue;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

/** Opt-in, display-only overlay. No screen contents, input, or accessibility events are read. */
public final class FuelBarService extends AccessibilityService {
 static volatile boolean connected;
 static final String SHOW_COST="bar_show_trip_cost";
 private final Handler handler=new Handler(Looper.getMainLooper());
 private WindowManager wm;
 private TextView view;
 private WindowManager.LayoutParams lp;
 private SharedPreferences prefs;
 private long retryAfter;
 private int renderedMode=-1,renderedActive=-1;
 private int renderedFuelEnd=-1;
 /** Vector redraws of the chosen flame/LPG and pump, identical bounds. */
 private static final class FuelIcon extends ReplacementSpan {
  final int mode;
  FuelIcon(int mode){this.mode=mode;}
  float size(Paint p){return p.getTextSize()*1.35f;}
  @Override public int getSize(Paint p,CharSequence t,int start,int end,Paint.FontMetricsInt fm){
   if(fm!=null){int half=(int)Math.ceil(size(p)/2);float center=(p.ascent()+p.descent())/2;fm.ascent=Math.min(fm.ascent,(int)Math.floor(center-half));fm.descent=Math.max(fm.descent,(int)Math.ceil(center+half));fm.top=Math.min(fm.top,fm.ascent);fm.bottom=Math.max(fm.bottom,fm.descent);}
   return (int)Math.ceil(size(p)+p.getTextSize()*0.25f);
  }
  static Path flame(){
   Path f=new Path();
   f.moveTo(10,0);f.cubicTo(18,5,17,9,15,12);f.cubicTo(19,10,19,7,19,7);
   f.cubicTo(25,16,20,24,14,24);f.cubicTo(19,18,12,16,12,12);
   f.cubicTo(6,17,6,21,9,24);f.cubicTo(0,23,-2,16,4,10);f.cubicTo(10,5,11,3,10,0);f.close();return f;
  }
  @Override public void draw(Canvas c,CharSequence t,int start,int end,float x,int top,int y,int bottom,Paint source){
   Paint p=new Paint(source);p.setColor(OverlayText.indicatorColor(mode));p.setAntiAlias(true);p.setStyle(Paint.Style.FILL);
   float s=size(source);int save=c.save();c.translate(x,y+(source.ascent()+source.descent())/2-s/2);c.scale(s/24,s/24);
   if(mode==10){
    int inner=c.save();c.translate(1.5f,0.5f);c.scale(0.93f,0.64f);c.drawPath(flame(),p);c.restoreToCount(inner);
    p.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));p.setTextSize(9.5f);p.setTextAlign(Paint.Align.CENTER);c.drawText("LPG",12,23,p);
   }else{
    Path body=new Path();body.setFillType(Path.FillType.EVEN_ODD);body.addRoundRect(2,1,15,22,2,2,Path.Direction.CW);body.addRoundRect(4.5f,3.5f,12.5f,8,0.8f,0.8f,Path.Direction.CW);
    Path cut=flame();android.graphics.Matrix matrix=new android.graphics.Matrix();matrix.setScale(0.29f,0.37f);matrix.postTranslate(5,10);cut.transform(matrix);body.addPath(cut);c.drawPath(body,p);
    c.drawRoundRect(0.5f,20.5f,16.5f,23,1,1,p);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.1f);p.setStrokeCap(Paint.Cap.ROUND);
    Path hose=new Path();hose.moveTo(15,13);hose.cubicTo(18,13,17,20,20,20);hose.cubicTo(23,20,22,15,22,9);hose.lineTo(18.5f,5.5f);c.drawPath(hose,p);
   }
   c.restoreToCount(save);
  }
 }
 private final Runnable refresh=new Runnable(){public void run(){
  if(!connected)return;
  try{update();}catch(RuntimeException e){remove();retryAfter=SystemClock.elapsedRealtime()+5000;}
  handler.postDelayed(this,500);
 }};
 @Override protected void onServiceConnected(){
  super.onServiceConnected();connected=true;
  prefs=getSharedPreferences("lpg",0);wm=getSystemService(WindowManager.class);
  handler.removeCallbacks(refresh);handler.post(refresh);
 }
 private double number(String key,double fallback){return Double.longBitsToDouble(prefs.getLong(key,Double.doubleToLongBits(fallback)));}
 private int limit(int value,int low,int high){return Math.max(low,Math.min(high,value));}
 private static CharSequence styledText(String text,int mode,int active,int fuelEnd){
  SpannableString styled=new SpannableString(text);
  styled.setSpan(new FuelIcon(mode),0,1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  styled.setSpan(new ForegroundColorSpan(OverlayText.selectedTextColor(mode,active)),1,fuelEnd,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  int start=OverlayText.distanceUnitStart(text);
  if(start>=0){
   styled.setSpan(new RelativeSizeSpan(OverlayText.LITRE_SCALE),start,start+2,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
   styled.setSpan(new RelativeSizeSpan(OverlayText.DISTANCE_SCALE),start+2,start+"л/100 км".length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  }
  return styled;
 }
 private void update(){
  long now=SystemClock.elapsedRealtime();
  PowerManager power=getSystemService(PowerManager.class);
  KeyguardManager key=getSystemService(KeyguardManager.class);
  if(wm==null||!prefs.getBoolean("bar_enabled",false)||power==null||!power.isInteractive()||key==null||key.isKeyguardLocked()){remove();return;}
  boolean fresh,idle,showCost;
  int lastMode,mode,active;
  double mean,petrolMean,lph,cost;
  synchronized(StagMonitorService.BAR_LOCK){
   fresh=prefs.getBoolean("resume_requested",false)&&StagMonitorService.active&&OverlayText.fresh(now,prefs.getLong("stag_at",0),3000);
   double c=FuelModel.effectiveCoefficient(number("gc_coef",0));
   mean=StagMonitorService.savedAverage(prefs,c);
   petrolMean=StagMonitorService.savedPetrolAverage(prefs,PetrolModel.configuredMultiplier(number("petrol_factor",1)));
   idle=fresh&&OverlayText.fresh(now,prefs.getLong("bar_idle_at",0),3000);
   lph=fresh?FuelModel.lph(c,number("gas_display_rate",Double.NaN)):Double.NaN;
   lastMode=prefs.getInt("last_fuel_mode",0);
   active=OverlayText.indicatorMode(lastMode,fresh,prefs.getInt("last_engine_rpm",0));
   mode=OverlayText.selectedFuel(prefs.getInt("bar_selected_fuel",10),0,false,Double.NaN);
   showCost=prefs.getBoolean(SHOW_COST,false);
   cost=showCost?StagMonitorService.savedJourneyCost(prefs):Double.NaN;
  }
  double speed=ObdMonitorService.active&&OverlayText.fresh(now,prefs.getLong("obd_at",0),3500)?number("obd_speed",Double.NaN):Double.NaN;
  String fuel=OverlayText.selectedConsumption(mode,active,mean,petrolMean,lph,speed,idle);
  String text="\ufffc"+TripCost.overlay(fuel,showCost,cost);
  int fuelEnd=1+fuel.length();
  Rect bounds=wm.getMaximumWindowMetrics().getBounds();
  int w=bounds.width(),h=bounds.height();
  if(w<=0||h<=0){remove();return;}
  int x=Math.round(w*limit(prefs.getInt("bar_x",185),0,850)/1000f);
  int cy=Math.round(h*limit(prefs.getInt("bar_y",38),10,150)/1000f);
  float font=Math.max(10,h*limit(prefs.getInt("bar_font",28),12,65)/1000f);
  int height=Math.max(20,Math.round(font*1.55f)),y=Math.max(0,cy-height/2);
  if(view==null){
   if(now<retryAfter)return;
   TextView t=new TextView(this);
   t.setTextColor(Color.WHITE);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
   t.setIncludeFontPadding(false);t.setSingleLine(true);t.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);
   t.setTextSize(TypedValue.COMPLEX_UNIT_PX,font);t.setText(styledText(text,mode,active,fuelEnd));t.setPadding(0,0,0,0);
   WindowManager.LayoutParams p=new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,height,
    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
    PixelFormat.TRANSLUCENT);
   p.gravity=Gravity.TOP|Gravity.LEFT;p.x=x;p.y=y;p.setFitInsetsTypes(0);
   p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
   p.setTitle("STAG LPG fuel display");
   wm.addView(t,p);view=t;lp=p;renderedMode=mode;renderedActive=active;renderedFuelEnd=fuelEnd;
  }else{
   if(Math.abs(view.getTextSize()-font)>0.1f)view.setTextSize(TypedValue.COMPLEX_UNIT_PX,font);
   if(renderedMode!=mode||renderedActive!=active||renderedFuelEnd!=fuelEnd||!text.contentEquals(view.getText())){
    view.setText(styledText(text,mode,active,fuelEnd));renderedMode=mode;renderedActive=active;renderedFuelEnd=fuelEnd;
   }
   if(lp.x!=x||lp.y!=y||lp.height!=height){lp.x=x;lp.y=y;lp.height=height;wm.updateViewLayout(view,lp);}
  }
 }
 private void remove(){if(view!=null){try{wm.removeViewImmediate(view);}catch(RuntimeException ignored){}view=null;lp=null;}}
 @Override public void onAccessibilityEvent(AccessibilityEvent ignored){}
 @Override public void onInterrupt(){}
 @Override public boolean onUnbind(android.content.Intent i){connected=false;handler.removeCallbacks(refresh);remove();return super.onUnbind(i);}
 @Override public void onDestroy(){connected=false;handler.removeCallbacks(refresh);remove();super.onDestroy();}
}
