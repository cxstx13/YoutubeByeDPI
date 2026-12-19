package com.revanced.patches.youtube.network.dpi;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.preference.Preference;
import android.util.AttributeSet;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;

@SuppressWarnings("deprecation")
public final class ByeDpiPreference extends Preference {
    public ByeDpiPreference(Context context, AttributeSet attrs) {
        super(context,attrs);
        setTitle("ByeDPI");
        setSelectable(true);
        setPersistent(false);
        final int px=Math.round(24*context.getResources().getDisplayMetrics().density);
        setIcon(new NetworkIcon(px));
    }
    private static final class NetworkIcon extends Drawable {
            private final int px;
            NetworkIcon(int px){this.px=px;}
            private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
            { brush.setStyle(Paint.Style.STROKE); brush.setColor(0xff84afff);brush.setStrokeCap(Paint.Cap.ROUND); }
            @Override public int getIntrinsicWidth(){return px;}
            @Override public int getIntrinsicHeight(){return px;}
            @Override public void draw(Canvas c){
                Rect b=getBounds(); c.save();c.translate(b.left,b.top);c.scale(b.width()/24f,b.height()/24f);
                brush.setStrokeWidth(2);c.drawCircle(12,12,9.5f,brush);c.drawLine(8,12,8,15,brush);c.drawLine(12,10,12,15,brush);c.drawLine(16,7,16,15,brush);c.restore();
            }
            @Override public void setAlpha(int alpha){brush.setAlpha(alpha);invalidateSelf();}
            @Override public void setColorFilter(ColorFilter filter){brush.setColorFilter(filter);invalidateSelf();}
            @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    @Override protected void onClick(){
        Context ctx=getContext();
        for(int i=0;i<12 && ctx instanceof ContextWrapper && !(ctx instanceof Activity);i++)ctx=((ContextWrapper)ctx).getBaseContext();
        ByeDpiNative.showSettingsDialog(ctx instanceof Activity?(Activity)ctx:ByeDpiNative.resumedActivity());
    }
}
