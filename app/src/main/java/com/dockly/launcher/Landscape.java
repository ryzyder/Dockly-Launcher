package com.dockly.launcher;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/** Fotografía única. El brillo sobre el agua se calcula sin cargar secuencias de imágenes. */
final class Landscape extends Drawable {
    final Bitmap image;
    final int id;
    final boolean animated;
    final int level;
    final Paint photo=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    final Paint veil=new Paint(), pattern=new Paint(), glow=new Paint(Paint.ANTI_ALIAS_FLAG);
    final Runnable redraw=this::invalidateSelf;
    final boolean weave;
    long until;
    final float x,y;
    Landscape(Bitmap image,int id,int level,boolean animated,boolean weave){
        this.image=image;this.id=id;this.level=level;this.animated=animated;this.weave=weave;
        x=id==R.drawable.aurora?.52f:id==R.drawable.ocean_night?.708f:id==R.drawable.ocean_beach?.66f:.673f;
        y=id==R.drawable.aurora?.696f:id==R.drawable.ocean_night?.557f:id==R.drawable.ocean_beach?.5f:.614f;
        if(weave){
            Bitmap tile=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888);
            for(int i=0;i<8;i++){
                tile.setPixel(i,i,0x0f000000);tile.setPixel(i,(i+4)%8,0x0f000000);
                tile.setPixel(i,(i+1)%8,0x06ffffff);tile.setPixel(i,(i+5)%8,0x06ffffff);
            }
            pattern.setShader(new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT));
        }
        glow.setColor(id==R.drawable.aurora?0xffadffe1:id==R.drawable.ocean_night?0xffcde6ff:0xffffe8ae);
        glow.setStrokeCap(Paint.Cap.ROUND);
        wake();
    }
    void wake(){
        if(!animated)return;
        long now=SystemClock.uptimeMillis();boolean asleep=now>=until;until=now+25000;
        if(asleep)invalidateSelf();
    }
    void pause(){until=0;unscheduleSelf(redraw);}
    @Override protected void onBoundsChange(Rect b){
        if(b.height()==0)return;
        veil.setShader(new LinearGradient(0,0,0,b.height(),new int[]{0x6c031225,0x08010B16,0x20030A15,0x6c020B17,0x97000917},null,Shader.TileMode.CLAMP));
    }
    @Override public void draw(Canvas c){
        Rect b=getBounds();
        c.drawBitmap(image,null,b,photo);
        long now=SystemClock.uptimeMillis();
        if(animated && now<until && getCallback() instanceof View && ((View)getCallback()).isShown()){
            float w=b.width(),h=b.height(),t=(now%1000000)/1000f;
            for(int i=0;i<48;i++){
                float dist=(i*37%101)*.00145f;
                float lineX=x+((i*71%97)/97f-.5f)*(.046f+dist*.85f);
                double phase=t*(1.15+i%5*.32)+i*7.55;
                float bright=(float)Math.max(0,Math.sin(phase));
                float left=w*(lineX+.002f*(float)Math.sin(phase*.75));
                float top=h*(y+dist+.0012f*(float)Math.sin(phase*.9));
                glow.setAlpha((int)(bright*bright*(95+i%4*19)));
                glow.setStrokeWidth(Math.max(1,h*.0015f));
                c.drawLine(left,top,left+w*(.0015f+.006f*bright),top,glow);
            }
            unscheduleSelf(redraw);scheduleSelf(redraw,now+125);
        }
        if(weave)c.drawRect(b,pattern);
        c.drawRect(b,veil);
        if(level>0)c.drawColor(level==1?0x16030a17:0x40030a17);
    }
    @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    @Override public void setAlpha(int a){}
    @Override public void setColorFilter(ColorFilter f){}
}
