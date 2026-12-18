package app.playpark.parkcaddy;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.appcompat.widget.SwitchCompat;
import java.util.function.Consumer;

/** Settings and setup panels share a single back stack and one visual hierarchy. */
final class CaddyPanel extends LinearLayout {
  static final int INK=0xff0c312a,MUTED=0xff4e695f,TEAL=0xff006b52,LIME=0xffdfff49,
      CANVAS=0xfff2f6f3,SPRING=0xffe0f3e9,RED=0xffab332b;
  final LinearLayout body;
  private final android.content.Context host;
  private final float density;
  public CaddyPanel(android.content.Context context){
    this(context,"설정",null,()->{});
  }
  CaddyPanel(android.content.Context activity,String title,Runnable back,Runnable close){
    super(activity);host=activity;density=getResources().getDisplayMetrics().density;
    setOrientation(VERTICAL);setBackgroundColor(CANVAS);setClickable(true);setFocusableInTouchMode(true);
    setAccessibilityPaneTitleCompat(title);
    LinearLayout head=rowLayout();head.setBackgroundColor(0xff022b24);head.setPadding(dp(8),dp(4),dp(8),dp(4));
    if(back!=null)head.addView(actionIcon(R.drawable.ic_pc_back,"이전 화면",back),new LayoutParams(dp(48),dp(48)));
    else{
      ImageView icon=new ImageView(host);icon.setImageResource(R.drawable.parkcaddy_launcher_art);
      icon.setPadding(dp(7),dp(7),dp(7),dp(7));head.addView(icon,new LayoutParams(dp(48),dp(48)));
    }
    TextView name=text(title,19,Color.WHITE,true);name.setPadding(dp(6),0,0,0);
    head.addView(name,new LayoutParams(0,-2,1));
    head.addView(actionIcon(R.drawable.ic_close,"측정으로 돌아가기",close),new LayoutParams(dp(48),dp(48)));
    addView(head,new LayoutParams(-1,-2));
    ScrollView pages=new ScrollView(host);pages.setVerticalScrollBarEnabled(false);
    body=new LinearLayout(host);body.setOrientation(VERTICAL);body.setPadding(dp(17),dp(6),dp(17),dp(26));
    pages.addView(body,new ScrollView.LayoutParams(-1,-2));
    addView(pages,new LayoutParams(-1,0,1));
  }
  private void setAccessibilityPaneTitleCompat(String title){
    androidx.core.view.ViewCompat.setAccessibilityPaneTitle(this,title);
  }
  int dp(int v){return Math.round(density*v);}
  private View actionIcon(int res,String description,Runnable click){
    ImageButton b=new ImageButton(host);b.setImageResource(res);
    b.setContentDescription(description);b.setPadding(dp(12),dp(12),dp(12),dp(12));b.setBackgroundColor(Color.TRANSPARENT);
    b.setOnClickListener(v->click.run());return b;
  }
  private LinearLayout rowLayout(){
    LinearLayout block=new LinearLayout(host);block.setGravity(Gravity.CENTER_VERTICAL);return block;
  }
  private GradientDrawable shape(int color,int radius){
    GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
  }
  TextView text(String s,int size,int color,boolean strong){
    TextView t=new TextView(host);t.setText(s);t.setTextSize(size);t.setTextColor(color);
    if(strong)t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setIncludeFontPadding(false);t.setLineSpacing(dp(3),1f);return t;
  }
  private LayoutParams gap(int n){LayoutParams lp=new LayoutParams(-1,-2);lp.topMargin=dp(n);return lp;}
  void space(View v,int top){body.addView(v,gap(top));}
  void section(String title){space(text(title,13,TEAL,true),19);}
  void learningSection(String label){
    LinearLayout row=rowLayout();
    ImageView icon=new ImageView(host);icon.setImageResource(R.drawable.ic_pc_learn);icon.setColorFilter(TEAL);
    LayoutParams box=new LayoutParams(dp(18),dp(18));box.rightMargin=dp(7);row.addView(icon,box);
    row.addView(text(label,13,TEAL,true),new LayoutParams(0,-2,1));space(row,19);
  }
  void comparison(String mark,String current,String after,boolean heading){
    LinearLayout row=rowLayout();row.setPadding(dp(14),dp(9),dp(14),dp(9));
    row.setBackground(shape(heading?SPRING:Color.WHITE,10));
    String[] labels={mark,current,after};
    for(int i=0;i<3;i++){
      TextView col=text(labels[i],heading?13:15,heading||i==2?TEAL:INK,heading||i==2);
      col.setGravity(i==0?Gravity.START:Gravity.END);
      row.addView(col,new LayoutParams(0,-2,i==0?.8f:1.2f));
    }
    space(row,heading?8:2);
  }
  TextView note(String s){
    TextView t=text(s,14,MUTED,false);space(t,9);return t;
  }
  TextView hero(String caption,String value,String explanation){
    LinearLayout group=new LinearLayout(host);group.setOrientation(VERTICAL);group.setBackground(shape(0xff073b30,20));
    group.setPadding(dp(18),dp(16),dp(18),dp(17));
    group.addView(text(caption,13,0xffb0d6c9,true));
    TextView main=text(value,20,LIME,true);group.addView(main,gap(8));
    if(!explanation.isEmpty())group.addView(text(explanation,13,0xfff2fff8,false),gap(8));
    space(group,11);return main;
  }
  private LinearLayout option(int icon,String label,String detail){
    LinearLayout r=rowLayout();r.setMinimumHeight(dp(64));r.setPadding(dp(14),dp(12),dp(11),dp(12));r.setBackground(shape(Color.WHITE,16));
    if(icon!=0){
      ImageView symbol=new ImageView(host);symbol.setImageResource(icon);symbol.setColorFilter(TEAL);
      symbol.setBackground(shape(SPRING,11));symbol.setPadding(dp(8),dp(8),dp(8),dp(8));
      LayoutParams size=new LayoutParams(dp(36),dp(36));size.rightMargin=dp(12);r.addView(symbol,size);
    }
    LinearLayout names=new LinearLayout(host);names.setOrientation(VERTICAL);names.setPadding(0,0,dp(6),0);
    names.addView(text(label,16,INK,true));if(!detail.isEmpty())names.addView(text(detail,13,MUTED,false),gap(4));
    r.addView(names,new LayoutParams(0,-2,1));space(r,8);return r;
  }
  View action(int icon,String label,String detail,Runnable click){
    LinearLayout r=option(icon,label,detail);
    ImageView arrow=new ImageView(host);arrow.setImageResource(R.drawable.ic_pc_back);arrow.setRotation(180);arrow.setColorFilter(0xff69867d);
    r.addView(arrow,new LayoutParams(dp(22),dp(22)));r.setOnClickListener(v->click.run());
    r.setContentDescription(label+" "+detail);
    return r;
  }
  SwitchCompat toggle(String name,String detail,boolean value,Consumer<Boolean> on){
    LinearLayout r=option(0,name,detail);SwitchCompat s=new SwitchCompat(host);
    s.setChecked(value);s.setContentDescription(name);s.setMinHeight(dp(40));
    int[][] states={{android.R.attr.state_checked},{}};
    s.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xff66c9a1,0xffc3d1cb}));
    s.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{TEAL,0xff72877f}));
    s.setOnCheckedChangeListener((v,yes)->on.accept(yes));
    r.addView(s,new LayoutParams(-2,-2));r.setOnClickListener(v->{if(s.isEnabled())s.toggle();});return s;
  }
  Button button(String title,boolean primary,Runnable click){
    Button b=new Button(host);b.setAllCaps(false);b.setText(title);b.setTextSize(16);b.setTypeface(Typeface.DEFAULT_BOLD);
    b.setTextColor(primary?Color.WHITE:INK);b.setMinimumHeight(dp(52));b.setStateListAnimator(null);
    b.setBackgroundTintList(null);b.setBackground(shape(primary?TEAL:0xffe1ebe5,15));b.setOnClickListener(v->click.run());
    space(b,12);return b;
  }
  void footer(String title,Runnable click){
    Button b=button(title,true,click);body.removeView(b);LayoutParams lp=gap(0);
    lp.setMargins(dp(16),dp(7),dp(16),dp(10));addView(b,lp);
  }
  void meterStrip(){
    LinearLayout strip=rowLayout();strip.setPadding(dp(8),dp(8),dp(8),dp(8));strip.setBackground(shape(Color.WHITE,14));
    for(int i:new int[]{0,1,3,5}){
      TextView v=text(i+" m\n"+(i==0?"시작":i==5?"검증":"측정"),14,i==5?TEAL:INK,true);
      v.setGravity(Gravity.CENTER);v.setBackground(shape(i==5?SPRING:Color.WHITE,10));strip.addView(v,new LayoutParams(0,dp(54),1));
    }
    space(strip,12);
  }
}
