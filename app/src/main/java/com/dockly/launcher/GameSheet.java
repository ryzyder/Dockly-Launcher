package com.dockly.launcher;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Future;

/** A selected catalog entry. Only the two play/storage actions may fetch the ROM. */
final class GameSheet {
    final GamesActivity a;
    final GamesActivity.SheetItem item;
    final Dialog dialog;
    final float scale;
    final LinearLayout actions;
    final ImageView cover;
    final TextView summary,credit,placeholder,coverButton;
    Future<?> lookup;
    GameSummary info;

    int px(int n){return Math.round(n*scale);}
    TextView label(String value,int size,int color,boolean medium){
        TextView t=new TextView(a);
        t.setText(value);t.setTextSize(0,px(size));t.setTextColor(color);
        t.setTypeface(Typeface.create(medium?"sans-serif-medium":"sans-serif",0));
        t.setIncludeFontPadding(false);t.setGravity(Gravity.CENTER_VERTICAL);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }
    LinearLayout column(){
        LinearLayout v=new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);v.setClipChildren(false);v.setClipToPadding(false);
        return v;
    }
    TextView action(String name,Runnable tap){
        TextView t=label(name,17,Color.WHITE,true);
        t.setSingleLine();t.setPadding(px(18),0,px(18),0);t.setGravity(Gravity.CENTER);
        t.setFocusable(true);t.setClickable(true);Pointer.hover(t);t.setDefaultFocusHighlightEnabled(false);
        t.setBackground(a.glass(px(18),px(1),0x30ffffff,0x0affffff,false));
        t.setOnFocusChangeListener((v,f)->{
            t.setBackground(f?a.glass(px(18),px(3),0x65ffffff,0x32ffffff,true):
                    a.glass(px(18),px(1),0x30ffffff,0x0affffff,false));
            MainActivity.Glass.pop(t,f,1.045f);
        });
        t.setOnClickListener(v->tap.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,px(48));
        if(actions.getChildCount()>0)lp.leftMargin=px(12);
        actions.addView(t,lp);
        return t;
    }

    GameSheet(GamesActivity activity,GamesActivity.SheetItem it){
        a=activity;item=it;
        android.util.DisplayMetrics metrics=a.getResources().getDisplayMetrics();
        scale=Math.min(metrics.widthPixels/1280f,metrics.heightPixels/720f);
        dialog=new Dialog(a,android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout root=new FrameLayout(a);
        root.setBackgroundColor(0x99010816);
        root.setOnClickListener(v->dialog.dismiss());
        LinearLayout box=column();box.setClickable(true);
        box.setBackground(a.glass(px(34),px(2),0xed223854,0xf00a1426,false));
        box.setPadding(px(32),px(32),px(32),px(30));
        root.addView(box,new FrameLayout.LayoutParams(px(954),-2,Gravity.CENTER));
        LinearLayout body=new LinearLayout(a);
        box.addView(body,new LinearLayout.LayoutParams(-1,px(318)));
        FrameLayout image=new FrameLayout(a);
        image.setBackground(a.glass(px(20),px(1),0x30ffffff,0x0fffffff,false));
        image.setClipToOutline(true);
        image.setOutlineProvider(new ViewOutlineProvider(){
            public void getOutline(View v,Outline o){o.setRoundRect(0,0,v.getWidth(),v.getHeight(),px(20));}
        });
        body.addView(image,new LinearLayout.LayoutParams(px(236),-1));
        placeholder=label(it.name.substring(0,1).toUpperCase(Locale.ROOT),82,0x66ffffff,true);
        placeholder.setGravity(Gravity.CENTER);image.addView(placeholder);
        cover=new ImageView(a);cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.addView(cover,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout details=column();details.setPadding(px(30),0,0,0);
        body.addView(details,new LinearLayout.LayoutParams(0,-1,1));
        String meta=Games.sys(it.sys).name+(it.bytes>0?String.format(Locale.getDefault(),"   ·   %.2f MB",it.bytes/1048576.0):"");
        TextView system=label(meta,17,0xffb5d9ff,true);system.setSingleLine();
        details.addView(system,new LinearLayout.LayoutParams(-1,px(26)));
        TextView title=label(it.name,32,Color.WHITE,true);title.setMaxLines(2);
        title.setPadding(0,px(5),0,px(5));
        details.addView(title);
        TextView profile=label(Tr.t("Perfil")+"  ·  "+a.profileName(a.profileId()),16,0xccffffff,true);
        profile.setSingleLine();details.addView(profile,new LinearLayout.LayoutParams(-1,px(26)));
        summary=label(Tr.t("Buscando resumen…"),19,0xeeffffff,false);
        summary.setGravity(Gravity.TOP);summary.setPadding(0,px(14),0,0);
        summary.setLineSpacing(px(3),1);summary.setMaxLines(6);
        details.addView(summary,new LinearLayout.LayoutParams(-1,0,1));
        credit=label("",14,0xffb5d9ff,false);credit.setSingleLine();
        details.addView(credit,new LinearLayout.LayoutParams(-1,px(26)));
        boolean temp=a.tempAvailable(it);
        String warning=Tr.t(temp?"Temporal · Al salir se borra la ROM. Se conserva lo que guardes en el juego. Para volver a jugar necesitas internet.":
                "La descarga temporal requiere EmuCore 0.0.4 o posterior y un núcleo compatible.");
        TextView note=label(warning+"\n"+Tr.t("Completa · Guarda la ROM para jugar sin conexión."),16,0xdfffffff,false);
        note.setPadding(0,px(18),0,px(18));note.setLineSpacing(px(3),1);
        box.addView(note,new LinearLayout.LayoutParams(-1,-2));
        actions=new LinearLayout(a);actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setClipChildren(false);actions.setClipToPadding(false);
        box.addView(actions,new LinearLayout.LayoutParams(-1,px(54)));
        if(temp)action(Tr.t("Temporal"),()->{dialog.dismiss();a.download(it,null,true);});
        action(Tr.t("Completa"),()->{dialog.dismiss();a.download(it,null,false);});
        coverButton=action(Tr.t("Bajar carátula"),()->requestCover(true));
        action(Tr.t("Fuente"),this::source);
        action(Tr.t("Cancelar"),dialog::dismiss);
        dialog.setContentView(root);
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        dialog.getWindow().setLayout(-1,-1);
        dialog.setOnDismissListener(d->{if(lookup!=null)lookup.cancel(true);});
    }

    void show(){
        dialog.show();actions.getChildAt(0).requestFocus();
        requestCover(a.prefs.getBoolean("autoArt",true));
        lookup=a.pool.submit(()->{
            GameSummary found=null;
            try{found=GameSummary.lookup(a.getCacheDir(),item.g,Tr.lang(),a.artKey(item.g));}
            catch(Exception ignored){}
            final GameSummary value=found;
            a.h.post(()->{
                if(!dialog.isShowing()||a.destroyed)return;
                info=value;
                summary.setText(value==null?Tr.t("Sin resumen disponible para este título."):GameSummary.brief(value.text,item.name.length()>32?218:275));
                if(value!=null)credit.setText("Wikipedia  ·  "+value.language.toUpperCase(Locale.ROOT)+"  ·  CC BY-SA 4.0");
            });
        });
    }

    void requestCover(boolean fetch){
        if(cover.getDrawable()!=null)return;
        if(a.artRunning&&fetch&&!a.artFile(item.g).exists()){
            Toast.makeText(a,Tr.t("Espera a que termine la tarea en curso"),Toast.LENGTH_SHORT).show();
            return;
        }
        boolean download=fetch&&!a.artFile(item.g).exists();
        if(download){
            a.artRunning=true;a.stopArt=false;
            coverButton.setEnabled(false);coverButton.setText(Tr.t("Buscando…"));
        }
        a.pool.execute(()->{
            if(download)a.fetchSingle(item.g);
            Bitmap bitmap=GamesActivity.thumbnail(a.artFile(item.g));
            a.h.post(()->{
                if(download){a.artRunning=false;a.stopArt=false;}
                if(a.destroyed)return;
                if(bitmap!=null){
                    GamesActivity.mem.put(a.artKey(item.g),bitmap);
                    if(download)a.refreshView();
                }
                if(!dialog.isShowing())return;
                if(bitmap!=null){
                    cover.setImageBitmap(bitmap);placeholder.setVisibility(View.GONE);
                    coverButton.setText("✓ "+Tr.t("Carátula"));coverButton.setEnabled(false);
                }else if(download){
                    coverButton.setEnabled(true);coverButton.setText(Tr.t("Reintentar carátula"));
                    Toast.makeText(a,Tr.t(a.artFull?"Espacio insuficiente":"No se encontró carátula"),Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    void source(){
        if(info==null){Toast.makeText(a,summary.getText(),Toast.LENGTH_SHORT).show();return;}
        try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(info.link)));}
        catch(Exception e){
            new GlassDialog(a,"Wikipedia").message(info.link+"\nhttps://creativecommons.org/licenses/by-sa/4.0/")
                .button(Tr.t("Cerrar"),null).cancelable(true).show();
        }
    }
}
