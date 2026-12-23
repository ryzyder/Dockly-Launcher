package com.dockly.launcher;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import static android.view.KeyEvent.*;

final class Vista {
    final MainActivity a;
    final int style;
    final String[] names={"Lago","Bruma","Mosaico"};
    TextView label, count;
    View last, control;
    ImageView connection;
    final float u;
    static final int W=Color.WHITE;
    Vista(MainActivity a){
        this.a=a;
        u=a.getResources().getDisplayMetrics().widthPixels/1280f;
        style=Math.max(0,Math.min(2,a.prefs.getInt("vista",0)));
    }
    int px(float v){return Math.round(v*u);}
    GradientDrawable rounded(int c, int r, int border){
        GradientDrawable g=new GradientDrawable();
        g.setColor(c); g.setCornerRadius(px(r));
        if(border!=0)g.setStroke(Math.max(1,px(1)),border);
        return g;
    }
    TextView txt(String s,int size,boolean medium){
        TextView t=new TextView(a);
        t.setText(s); t.setTextColor(W); t.setSingleLine();
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        t.setTextSize(0,px(size));
        t.setTypeface(Typeface.create(medium?"sans-serif-medium":"sans-serif",0));
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }
    Drawable backdrop(){return backdrop(a.prefs.getString("theme","vista"));}
    Drawable backdrop(String key){
        if("black".equals(key))return new ColorDrawable(Color.BLACK);
        if("image".equals(key)){
            if(a.wallBmp==null)a.wallBmp=Ambient.sample(new java.io.File(a.getFilesDir(),"wallpaper.jpg"),1280,720,true);
            if(a.wallBmp!=null)return new Themes.Backdrop(Themes.ALL[0],a.wallBmp);
        }
        int id=wallpaperId(key,style);
        if(id!=0){
            Bitmap bitmap=null;
            if(a.rootView!=null && a.rootView.getBackground() instanceof Landscape){
                Landscape active=(Landscape)a.rootView.getBackground();
                if(active.id==id)bitmap=active.image;
            }
            int level=a.prefs.getInt("blur",0);
            if(a.panelRoot!=null && a.panelRoot.getBackground() instanceof Landscape){
                Landscape preview=(Landscape)a.panelRoot.getBackground();
                if(preview.id==id && preview.level==level)bitmap=preview.image;
            }
            if(bitmap==null){
                BitmapFactory.Options opts=new BitmapFactory.Options();opts.inScaled=false;
                opts.inPreferredConfig=Bitmap.Config.RGB_565;opts.inDither=true;
                bitmap=BitmapFactory.decodeResource(a.getResources(),id,opts);
            }
            if(bitmap!=null)return new Landscape(bitmap,id,level,Themes.isScene(key)&&a.prefs.getBoolean("anim",true),a.prefs.getBoolean("weave",true));
        }
        return palette(style);
    }
    static int wallpaperId(String key,int style){
        int id=0;
        switch(key){
            case "midnight":id=R.drawable.midnight;break;
            case "graphite":id=R.drawable.graphite;break;
            case "ocean":case "ocean_night":id=R.drawable.ocean_night;break;
            case "ocean_beach":id=R.drawable.ocean_beach;break;
            case "sunset":id=R.drawable.sunset;break;
            case "aurora":id=R.drawable.aurora;break;
            default: if(style==0)id=R.drawable.lago;
        }
        return id;
    }
    static Drawable palette(int style){
        if(style==1)return new Themes.Backdrop(new Themes.Theme("bruma","Bruma",
            new int[]{0xff0c112d,0xff2e3459,0xff111329},new float[][]{{0.82f,.36f,.5f},{.48f,.55f,.48f},{.09f,.64f,.4f}},
            new int[]{0xeeee9875,0xb18f70f4,0x994794cc}),null);
        return new Themes.Backdrop(new Themes.Theme("mosaico","Mosaico",
            new int[]{0xff07121c,0xff0c1b25,0xff080f1b},new float[][]{{.66f,.05f,.53f},{.2f,.48f,.4f}},
            new int[]{0x553590a5,0x332f5ee3}),null);
    }

    // Las secciones secundarias mantienen el mismo fondo en resolución reducida, sin animación.
    static Drawable section(android.app.Activity activity,android.content.SharedPreferences p){
        String key=p.getString("theme","vista");
        int style=p.getInt("vista",0);
        if("black".equals(key))return new ColorDrawable(Color.BLACK);
        int id=wallpaperId(key,style);
        Bitmap image=null;
        if("image".equals(key)){
            image=Ambient.sample(new java.io.File(activity.getFilesDir(),"wallpaper.jpg"),640,360,true);
        } else if(id!=0){
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inSampleSize=2;options.inScaled=false;options.inPreferredConfig=Bitmap.Config.RGB_565;
            image=BitmapFactory.decodeResource(activity.getResources(),id,options);
        }
        if(image==null)return palette(style);
        return new Landscape(image,id,2,false,p.getBoolean("weave",true));
    }
    void header(FrameLayout root){
        LinearLayout bar=a.topBar=new LinearLayout(a);
        bar.setGravity(Gravity.TOP);
        bar.setClipChildren(false);bar.setClipToPadding(false);
        LinearLayout time=new LinearLayout(a);
        time.setOrientation(LinearLayout.VERTICAL);
        TextClock clock=new TextClock(a);
        clock.setFormat24Hour("HH:mm");clock.setFormat12Hour("h:mm");
        clock.setTextSize(0,px(74));clock.setTextColor(W);
        clock.setLetterSpacing(-.05f);
        clock.setIncludeFontPadding(false);clock.setTypeface(Typeface.create("sans-serif-light",0));
        clock.setShadowLayer(px(8),0,px(2),0x3a000000);
        time.addView(clock);
        TextClock date=new TextClock(a);
        String fmt=android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(),"EEEEdMMMM");
        date.setFormat24Hour(fmt);date.setFormat12Hour(fmt);
        date.setTextColor(0xf5ffffff);date.setTextSize(0,px(21));date.setIncludeFontPadding(false);
        date.setPadding(px(4),px(1),0,0);date.setShadowLayer(px(6),0,1,0x88000000);
        time.addView(date);
        bar.addView(time,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout right=new LinearLayout(a);
        control=right;
        right.setGravity(Gravity.CENTER);right.setClipChildren(false);right.setClipToPadding(false);
        right.setBackground(rounded(0x45203049,32,0x60ffffff));
        right.setFocusable(true);right.setClickable(true);Pointer.noHighlight(right);
        right.setContentDescription(Tr.t("Centro de control"));
        Pointer.hover(right);
        connection=new ImageView(a);connection.setImageDrawable(a.glyph("wifi"));
        right.addView(connection,px(30),px(30));
        View separator=new View(a);separator.setBackgroundColor(0x55ffffff);
        LinearLayout.LayoutParams line=new LinearLayout.LayoutParams(Math.max(1,px(1)),px(22));
        line.leftMargin=line.rightMargin=px(16);right.addView(separator,line);
        ImageView sliders=new ImageView(a);sliders.setImageDrawable(symbol(0));right.addView(sliders,px(28),px(28));
        right.setOnFocusChangeListener((v,f)->{
            v.setBackground(rounded(f?0xf4ffffff:0x45203049,32,0x65ffffff));
            int c=f?0xff0f2035:W;
            connection.setColorFilter(c);sliders.setColorFilter(c);separator.setBackgroundColor(f?0x33000000:0x55ffffff);
            v.animate().cancel();v.setScaleX(1f);v.setScaleY(1f);
            if(f)a.sv.smoothScrollTo(0,0);
        });
        right.setOnKeyListener((v,k,e)->{
            if(k==KEYCODE_DPAD_DOWN&&e.getAction()==ACTION_DOWN){
                if(last!=null&&last.isAttachedToWindow())return last.requestFocus();
                if(a.dockRow.getChildCount()>0)return a.dockRow.getChildAt(0).requestFocus();
            }
            return false;
        });
        right.setOnClickListener(v->panel());
        LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(px(128),px(56));rp.topMargin=px(8);
        bar.addView(right,rp);
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-1,-2);
        p.setMargins(px(62),px(38),px(62),0);root.addView(bar,p);
    }
    void caption(LinearLayout column){
        LinearLayout row=new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        label=txt("",style==1?29:36,true);
        label.setLetterSpacing(-.025f);label.setShadowLayer(px(9),0,px(2),0x55000000);
        count=txt("",18,false);count.setTextColor(0xe6ffffff);
        count.setShadowLayer(px(5),0,px(1),0x66000000);
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));row.addView(count);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,px(68));
        p.leftMargin=p.rightMargin=px(style==1?142:68);column.addView(row,p);
    }
    void selected(View tile,String name){
        last=tile;label.setText(name);
        count.setText(tile.getParent()==a.dockRow && (a.lastCount>a.dockRow.getChildCount() || a.sysRow.getChildCount()>0) && style!=2?Tr.t("Todas las apps")+"   ↓":"");
    }
    Drawable rim(boolean f){
        GradientDrawable g=rounded(0,16,0);
        g.setStroke(f?px(4):Math.max(1,px(1)),f?W:0x38ffffff);
        return g;
    }
    Drawable tray(){
        if(style==2)return null;
        if(MainActivity.Glass.level==0)return rounded(0x77445468,32,0x55ffffff);
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            style==0?new int[]{0x807990a2,0x5946566d,0x746c778e}:new int[]{0x50ffffff,0x1cffffff,0x36ffffff});
        g.setCornerRadius(px(32));g.setStroke(Math.max(1,px(1)),MainActivity.Glass.level==2?0xaeffffff:0x72ffffff);
        return g;
    }
    Drawable symbol(int which){
        return new Drawable(){
            final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
            public void draw(Canvas c){
                Rect b=getBounds();int save=c.save();c.translate(b.left,b.top);c.scale(b.width()/28f,b.height()/28f);
                ink.setColor(W);ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(2);ink.setStrokeCap(Paint.Cap.ROUND);
                if(which==0){
                    c.drawRoundRect(2,3,26,12,5,5,ink);c.drawRoundRect(2,16,26,25,5,5,ink);
                    ink.setStyle(Paint.Style.FILL);c.drawCircle(7,7.5f,2.6f,ink);c.drawCircle(21,20.5f,2.6f,ink);
                }else if(which==1){
                    for(int i=0;i<4;i++){int x=3+(i%2)*13,y=3+(i/2)*13;c.drawRoundRect(x,y,x+9,y+9,2,2,ink);}
                }else if(which==2){
                    c.drawRoundRect(2,4,26,21,4,4,ink);c.drawLine(10,25,18,25,ink);
                }else if(which==3){
                    c.drawCircle(14,14,11,ink);c.drawLine(14,13,14,20,ink);c.drawPoint(14,8,ink);
                }else{
                    c.drawLine(5,4,23,24,ink);c.drawLine(23,4,5,24,ink);
                }
                c.restoreToCount(save);
            }
            public void setAlpha(int v){}
            public void setColorFilter(ColorFilter f){ink.setColorFilter(f);invalidateSelf();}
            public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
    }
    int columns(){
        return Math.max(5,Math.min(7,a.prefs.getInt("columns",6)));
    }
    Drawable sheet(){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0xf129394e,0xf1172335,0xf0101929});
        g.setCornerRadius(px(30));g.setStroke(Math.max(1,px(1)),0x55ffffff);return g;
    }
    void style(View v,boolean focused,boolean active){
        v.setBackground(rounded(focused?0xfff1f6fe:active?0x28ffffff:0x0bffffff,16,0));
        ink(v,focused);
    }
    void ink(View v,boolean focused){
        if(v instanceof TextView){
            TextView t=(TextView)v;
            if(t.getTag()==null)t.setTag(t.getCurrentTextColor());
            t.setTextColor(focused?0xff102139:(int)t.getTag());
        }else if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)ink(group.getChildAt(i),focused);
        }
    }
    void panel(){
        Dialog d=new Dialog(a,android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout root=new FrameLayout(a);root.setOnClickListener(v->d.dismiss());
        LinearLayout box=new LinearLayout(a);box.setOrientation(LinearLayout.VERTICAL);box.setClickable(true);
        box.setBackground(sheet());box.setPadding(px(16),px(24),px(16),px(16));
        TextView heading=txt(Tr.t("Centro de control"),29,true);heading.setLetterSpacing(-.023f);
        heading.setPadding(px(16),0,0,px(20));box.addView(heading);
        String[] titles={"Diseño", "Apps por fila", "Ajustes de "+a.getString(R.string.app_name), "Wi-Fi", "Información de red","Ajustes de Android TV","Cerrar"};
        Drawable[] icons={symbol(1),symbol(1),symbol(0),a.glyph("wifi"),symbol(3),symbol(2),symbol(4)};
        Runnable[] actions={()->{
            int next=(style+1)%3;
            a.prefs.edit().putInt("vista",next).apply();a.recreate();
        },()->{a.prefs.edit().putInt("columns",columns()==5?7:columns()-1).apply();a.recreate();},a::optionsMenu,()->a.start(new Intent(Settings.ACTION_WIFI_SETTINGS)),a::networkInfo,()->a.start(new Intent(Settings.ACTION_SETTINGS)),()->{}};
        LinearLayout[] opts=new LinearLayout[titles.length];
        for(int i=0;i<opts.length;i++){
            final int n=i;
            LinearLayout row=opts[i]=new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(16),0,px(16),0);
            row.setFocusable(true);row.setClickable(true);Pointer.noHighlight(row);Pointer.hover(row);
            ImageView icon=new ImageView(a);icon.setImageDrawable(icons[i]);row.addView(icon,px(28),px(28));
            TextView title=txt(Tr.t(titles[i]),i==2?18:20,true);title.setPadding(px(15),0,0,0);
            row.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            TextView value=txt(i==0?names[style]+"   ↻":i==1?columns()+"   ↻":i==6?"":"›",i<=1?18:26,false);
            row.addView(value);
            row.setBackground(rounded(0x10ffffff,17,0));
            row.setOnFocusChangeListener((v,f)->{
                int color=f?0xff112034:W;
                title.setTextColor(color);icon.setColorFilter(color);value.setTextColor(f?color:0xaaffffff);
                v.setBackground(rounded(f?0xfff4f8ff:0x10ffffff,17,0));
            });
            row.setOnClickListener(v->{d.dismiss();actions[n].run();});
            row.setOnKeyListener((v,key,e)->{
                if(e.getAction()!=ACTION_DOWN)return false;
                if(key==KEYCODE_DPAD_LEFT){d.dismiss();return true;}
                if(key==KEYCODE_DPAD_DOWN||key==KEYCODE_DPAD_UP)return opts[(n+(key==KEYCODE_DPAD_UP?-1:1)+opts.length)%opts.length].requestFocus();
                return false;
            });
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,px(61));rp.topMargin=px(7);box.addView(row,rp);
        }
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(px(398),-2,Gravity.TOP|Gravity.RIGHT);
        p.rightMargin=px(52);p.topMargin=px(39);root.addView(box,p);
        d.setContentView(root);Window win=d.getWindow();
        win.setBackgroundDrawable(new ColorDrawable(0x45010814));win.setLayout(-1,-1);
        win.getDecorView().setSystemUiVisibility(a.getWindow().getDecorView().getSystemUiVisibility());
        d.show();opts[0].requestFocus();
        box.setTranslationY(-px(8));box.setAlpha(0f);box.animate().translationY(0).alpha(1).setDuration(165).start();
    }
}
