import java.awt.Font;
import java.awt.font.FontRenderContext;

/** Native counterpart of the MIT GlassTabs/GlassLens interaction, in logical UI pixels. */
final class AdninGlassTabs {
    static final float PAD=3, GAP=3, ROW_STEP=24, ROW_HEIGHT=22;
    private static final FontRenderContext FONT_CONTEXT=new FontRenderContext(null,true,true);
    private static final Font FONT=new Font("Segoe UI",Font.BOLD,10);
    private static final Font CJK_FONT=new Font("Microsoft YaHei UI",Font.BOLD,10);
    static final class Spring {
        float x,v;
        void snap(float value){x=value;v=0;}
        boolean step(float target,float dt,double omega,double zeta){
            double d=x-target;
            if(zeta>0.9995){double b=v+omega*d,e=Math.exp(-omega*dt);x=target+(float)((d+b*dt)*e);v=(float)((v-omega*b*dt)*e);}
            else{
                double wd=omega*Math.sqrt(1-zeta*zeta),b=(v+zeta*omega*d)/wd,e=Math.exp(-zeta*omega*dt);
                double cos=Math.cos(wd*dt),sin=Math.sin(wd*dt),a=(d*cos+b*sin)*e;
                x=target+(float)a;v=(float)(e*wd*(b*cos-d*sin)-zeta*omega*a);
            }
            float scale=Math.max(1,Math.abs(target));
            if(Math.abs(x-target)<0.0005f*scale&&Math.abs(v)<0.005f*scale){snap(target);return false;}
            return true;
        }
    }
    final boolean vertical;
    final Spring cx=new Spring(),cy=new Spring(),w=new Spring(),h=new Spring(),open=new Spring(),bud=new Spring();
    float width,height;
    float[] x=new float[0],y=new float[0],widths=new float[0],hover=new float[0];
    String[] labels=new String[0];
    String language="";
    int selected=-1,downIndex=-1;
    boolean active,pressed,moved,apart,leaving;
    private boolean pending,wasTraveling;
    private long downAt,lightUntil;
    private float downX,downY,pointerX,pointerY,maximumWidth;

    AdninGlassTabs(boolean vertical){this.vertical=vertical;bud.snap(1);}
    void layout(String[] source,int available){
        String locale=AdninLanguage.getLanguage();
        if(labels.length==source.length&&language.equals(locale)&&maximumWidth==available)return;
        language=locale;maximumWidth=available;
        labels=new String[source.length];x=new float[source.length];y=new float[source.length];widths=new float[source.length];hover=new float[source.length];
        float total=PAD*2+GAP*(source.length-1);
        for(int i=0;i<source.length;i++){
            labels[i]=AdninLanguage.text(source[i]);Font font=FONT.canDisplayUpTo(labels[i])<0?FONT:CJK_FONT;
            widths[i]=Math.max(42,(float)Math.ceil(font.getStringBounds(labels[i],FONT_CONTEXT).getWidth())+20);total+=widths[i];
        }
        float factor=Math.min(1,(available-PAD*2-GAP*(source.length-1))/Math.max(1,total-PAD*2-GAP*(source.length-1)));
        float cursor=PAD;
        for(int i=0;i<source.length;i++){
            if(vertical){x[i]=PAD;y[i]=PAD+i*ROW_STEP;widths[i]=available-2*PAD;}
            else{x[i]=cursor;y[i]=PAD;widths[i]*=factor;cursor+=widths[i]+GAP;}
        }
        width=vertical?available:cursor-GAP+PAD;
        height=vertical?2*PAD+(source.length-1)*ROW_STEP+ROW_HEIGHT:26;
        if(selected>=0){selected=Math.min(selected,source.length-1);place(selected);}
    }
    float optionHeight(){return vertical?ROW_HEIGHT:height-PAD*2;}
    void reset(int index){selected=index;pressed=pending=moved=active=apart=leaving=false;lightUntil=0;open.snap(0);bud.snap(1);place(index);}
    private void place(int index){if(index<0||index>=x.length)return;cx.snap(x[index]+widths[index]/2);cy.snap(y[index]+optionHeight()/2);w.snap(widths[index]);h.snap(optionHeight());}
    int hit(float px,float py){
        for(int i=0;i<x.length;i++)if(px>=x[i]&&px<x[i]+widths[i]&&py>=y[i]&&py<y[i]+optionHeight())return i;
        return -1;
    }
    int nearest(float px,float py){
        int best=0;float distance=Float.MAX_VALUE;
        for(int i=0;i<x.length;i++){
            float d=vertical?Math.abs(py-y[i]-optionHeight()/2):Math.abs(px-x[i]-widths[i]/2);
            if(d<distance){best=i;distance=d;}
        }return best;
    }
    void down(int current,int index,float px,float py,long now){
        if(selected<0)reset(current);
        if(leaving)reset(current);
        pressed=true;pending=!active&&index!=current;downIndex=index;downAt=now;
        downX=pointerX=px;downY=pointerY=py;moved=false;
        if(!pending){active=true;apart=false;}
    }
    void move(float px,float py,long now){
        if(!pressed)return;
        if(!moved&&Math.abs(vertical?py-downY:px-downX)<3)return;
        moved=true;pointerX=vertical?downX:px;pointerY=vertical?py:downY;
        if(pending)appear();
    }
    private void appear(){
        pending=false;apart=active=true;leaving=false;int near=nearest(pointerX,pointerY);
        place(near);if(vertical)cy.snap(clamp(pointerY,y[0]+optionHeight()/2,y[y.length-1]+optionHeight()/2));
        else cx.snap(clamp(pointerX,x[0]+widths[0]/2,x[x.length-1]+widths[widths.length-1]/2));
        bud.snap(0);open.snap(1);
    }
    int up(float px,float py,boolean cancel){
        if(!pressed)return -1;
        // The last movement may arrive together with release, between two frames.
        if(!cancel)move(px,py,0);
        pressed=false;pending=false;
        int chosen=cancel?-1:moved?nearest(px,py):hit(px,py)==downIndex?downIndex:-1;
        if(chosen<0){if(apart)leaving=true;return -1;}
        apart=leaving=false;active=true;return chosen;
    }
    void cancel(){pressed=pending=moved=false;if(apart)leaving=true;}
    void step(int current,float dt,long now,float px,float py,boolean enabled){
        if(selected<0)reset(current);
        if(current!=selected){selected=current;pending=apart=leaving=false;active=true;}
        if(!enabled){reset(current);return;}
        if(pending&&now-downAt>=100000000L)appear();
        for(int i=0;i<hover.length;i++){
            float target=hit(px,py)==i?1:0;
            hover[i]=target+(hover[i]-target)*(float)Math.exp(-15*Math.max(0,dt));
            if(Math.abs(hover[i]-target)<0.005f)hover[i]=target;
        }
        if(!active)return;
        boolean dragging=pressed&&(moved||apart);
        int near=dragging?nearest(pointerX,pointerY):selected;
        float gx=x[near]+widths[near]/2,gy=y[near]+optionHeight()/2;
        if(dragging){if(vertical)gy=clamp(pointerY,y[0]+optionHeight()/2,y[y.length-1]+optionHeight()/2);
            else gx=clamp(pointerX,x[0]+widths[0]/2,x[x.length-1]+widths[widths.length-1]/2);}
        if(leaving){gx=cx.x;gy=cy.x;}
        double omega=dragging?40:14,zeta=dragging?0.999:0.75;
        boolean moving=cx.step(gx,dt,omega,zeta)|cy.step(gy,dt,omega,zeta)|w.step(widths[near],dt,omega,zeta)|h.step(optionHeight(),dt,omega,zeta);
        boolean traveling=!dragging&&Math.hypot(cx.x-gx,cy.x-gy)>(vertical?optionHeight():widths[near])*0.06f;
        if(wasTraveling&&!traveling&&!pressed&&!leaving)lightUntil=now+220000000L;
        wasTraveling=traveling;
        moving|=open.step(!leaving&&(pressed&&!pending||traveling||apart)?1:0,dt,16,0.6);
        moving|=bud.step(leaving?0:1,dt,16,0.6);
        if(leaving&&bud.x<0.02f||!moving&&!pressed&&now>=lightUntil)reset(selected);
    }
    float strength(){return clamp(open.x,0,1);}
    boolean glass(){return active&&(open.x>0.015f||pressed||leaving);}
    float lensWidth(){return w.x*(1+0.12f*clamp(open.x,-0.12f,1.15f))*clamp(bud.x,0,1.15f);}
    float lensHeight(){return h.x*(1+0.35f*clamp(open.x,-0.12f,1.15f))*clamp(bud.x,0,1.15f);}
    private static float clamp(float v,float a,float b){return Math.max(a,Math.min(b,v));}
}
