package ua.stag.lpgmonitor;
import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.*;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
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
 private static CharSequence styledText(String text){
  int start=OverlayText.distanceUnitStart(text);
  if(start<0)return text;
  SpannableString styled=new SpannableString(text);
  styled.setSpan(new RelativeSizeSpan(OverlayText.LITRE_SCALE),start,start+2,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  styled.setSpan(new RelativeSizeSpan(OverlayText.DISTANCE_SCALE),start+2,start+"л/100 км".length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  return styled;
 }
 private void update(){
  long now=SystemClock.elapsedRealtime();
  PowerManager power=getSystemService(PowerManager.class);
  KeyguardManager key=getSystemService(KeyguardManager.class);
  if(wm==null||!prefs.getBoolean("bar_enabled",false)||power==null||!power.isInteractive()||key==null||key.isKeyguardLocked()){remove();return;}
  boolean fresh=prefs.getBoolean("resume_requested",false)&&StagMonitorService.active&&OverlayText.fresh(now,prefs.getLong("stag_at",0),3000);
  double c=FuelModel.effectiveCoefficient(number("gc_coef",0));
  double mean;
  boolean idle;
  synchronized(StagMonitorService.BAR_LOCK){
   mean=StagMonitorService.savedAverage(prefs,c);
   idle=fresh&&OverlayText.fresh(now,prefs.getLong("bar_idle_at",0),3000);
  }
  double lph=fresh?FuelModel.lph(c,number("gas_display_rate",Double.NaN)):Double.NaN;
  double speed=ObdMonitorService.active&&OverlayText.fresh(now,prefs.getLong("obd_at",0),3500)?number("obd_speed",Double.NaN):Double.NaN;
  boolean showCost=prefs.getBoolean(SHOW_COST,false);
  int lastMode=prefs.getInt("last_fuel_mode",0);
  String text=TripCost.overlay(OverlayText.gasAccumulated(lph,speed,mean,idle,lastMode,fresh),showCost,
   showCost?StagMonitorService.savedJourneyCost(prefs):Double.NaN);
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
   t.setTextSize(TypedValue.COMPLEX_UNIT_PX,font);t.setText(styledText(text));t.setPadding(0,0,0,0);
   WindowManager.LayoutParams p=new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,height,
    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
    PixelFormat.TRANSLUCENT);
   p.gravity=Gravity.TOP|Gravity.LEFT;p.x=x;p.y=y;p.setFitInsetsTypes(0);
   p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
   p.setTitle("STAG LPG fuel display");
   wm.addView(t,p);view=t;lp=p;
  }else{
   if(Math.abs(view.getTextSize()-font)>0.1f)view.setTextSize(TypedValue.COMPLEX_UNIT_PX,font);
   if(!text.contentEquals(view.getText()))view.setText(styledText(text));
   if(lp.x!=x||lp.y!=y||lp.height!=height){lp.x=x;lp.y=y;lp.height=height;wm.updateViewLayout(view,lp);}
  }
 }
 private void remove(){if(view!=null){try{wm.removeViewImmediate(view);}catch(RuntimeException ignored){}view=null;lp=null;}}
 @Override public void onAccessibilityEvent(AccessibilityEvent ignored){}
 @Override public void onInterrupt(){}
 @Override public boolean onUnbind(android.content.Intent i){connected=false;handler.removeCallbacks(refresh);remove();return super.onUnbind(i);}
 @Override public void onDestroy(){connected=false;handler.removeCallbacks(refresh);remove();super.onDestroy();}
}
