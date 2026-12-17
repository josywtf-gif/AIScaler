package com.josywtf.aiscaler;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

// One moving capsule behind the labels; animates only paint, not layout.
final class LiquidSegments extends LinearLayout {
    private final GradientDrawable drop;
    private View chosen;
    private ValueAnimator animator;
    private float left, right, opacity;
    private boolean ready;
    LiquidSegments(Context c){
        super(c);setOrientation(HORIZONTAL);setGravity(android.view.Gravity.CENTER_VERTICAL);
        setBackground(Ui.glass(c,false,36));Ui.pad(this,5);setWillNotDraw(false);
        drop=Ui.glass(c,true,30);
    }
    void select(View view,boolean animate){
        if(chosen==view&&ready)return;
        chosen=view;
        if(!isLaidOut()||getWidth()==0){requestLayout();return;}
        move(animate);
    }
    private void stop(){if(animator!=null){animator.cancel();animator=null;}}
    private void move(boolean animated){
        stop();
        float endLeft=chosen==null?left:chosen.getLeft();
        float endRight=chosen==null?right:chosen.getRight();
        float endAlpha=chosen==null?0f:1f;
        if(!ready||!animated||!ValueAnimator.areAnimatorsEnabled()||!isAttachedToWindow()){
            left=endLeft;right=endRight;opacity=endAlpha;ready=true;invalidate();return;
        }
        final float l=left,r=right,a=opacity;
        final float direction=Math.signum((endLeft+endRight)-(l+r));
        final float stretch=Math.min(Ui.dp(getContext(),12),Math.abs(endLeft-l)*.16f);
        animator=ValueAnimator.ofFloat(0f,1f);
        animator.setDuration(300);animator.setInterpolator(new PathInterpolator(.2f,.75f,.2f,1f));
        animator.addUpdateListener(v->{
            float t=(float)v.getAnimatedValue();
            float bulge=(float)Math.sin(Math.PI*t)*stretch;
            left=l+(endLeft-l)*t-(direction<0?bulge:bulge*.25f);
            right=r+(endRight-r)*t+(direction>0?bulge:bulge*.25f);
            opacity=a+(endAlpha-a)*t;invalidate();
        });animator.start();
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        super.onLayout(changed,l,t,r,b);
        if(changed||!ready){ready=false;move(false);}
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        if(opacity<=0||right<=left)return;
        drop.setAlpha(Math.round(255*opacity));drop.setBounds(Math.round(Math.max(getPaddingLeft(),left)),getPaddingTop(),Math.round(Math.min(getWidth()-getPaddingRight(),right)),getHeight()-getPaddingBottom());drop.draw(canvas);
    }
    @Override protected void onDetachedFromWindow(){stop();ready=false;super.onDetachedFromWindow();}
}
