/** Official lens states/geometry, independent of any renderer or pointer device. */
public final class AdninGlassTabsTest {
    static int checks;
    static final String[] OPTIONS={"English","简体中文","繁體中文"};
    static void check(boolean b,String text){checks++;if(!b)throw new AssertionError(text);}
    static AdninGlassTabs tabs(boolean vertical){AdninGlassTabs t=new AdninGlassTabs(vertical);t.layout(OPTIONS,vertical?158:380);t.reset(0);return t;}
    static float x(AdninGlassTabs t,int i){return t.x[i]+t.widths[i]/2;}
    static float y(AdninGlassTabs t,int i){return t.y[i]+t.optionHeight()/2;}
    static void settle(AdninGlassTabs t,int index){for(int i=0;i<300;i++)t.step(index,1/120f,1000000000L+i*8333333L,-100,-100,true);}
    public static void main(String[] args){
        for(boolean vertical:new boolean[]{false,true}){
            AdninGlassTabs t=tabs(vertical);
            check(!t.glass()&&!t.active,"rest is the official flat capsule");
            check(Math.abs(t.x[0]-3)<0.01&&Math.abs(t.y[0]-3)<0.01,"concentric three-pixel track padding");
            check(vertical||t.width<380,"horizontal choices fit their labels instead of stretching across the card");
            t.down(0,2,x(t,2),y(t,2),0);
            t.step(0,0.05f,50000000L,x(t,2),y(t,2),true);
            check(t.selected==0&&!t.active,"short press on another option preserves the selection");
            int chosen=t.up(x(t,2),y(t,2),false);check(chosen==2,"tap commits on release");
            float from=vertical?t.cy.x:t.cx.x;
            t.step(chosen,1/120f,60000000L,-100,-100,true);
            check((vertical?t.cy.x:t.cx.x)>from,"quick click travels from the old option");
            for(int i=0;i<10;i++)t.step(chosen,1/120f,70000000L+i*8333333L,-100,-100,true);
            check(t.glass()&&t.lensHeight()>t.optionHeight(),"travel swells into a glass lens");
            settle(t,chosen);check(!t.active&&!t.glass(),"landed lens returns to the exact resting capsule");
            check(Math.abs(t.cx.x-x(t,2))<0.01&&Math.abs(t.cy.x-y(t,2))<0.01,"settles at the option center");
            t=tabs(vertical);t.down(0,2,x(t,2),y(t,2),0);
            t.step(0,0.05f,99000000L,-100,-100,true);check(!t.active,"100ms hold threshold is respected");
            t.step(0,1/120f,101000000L,-100,-100,true);
            check(t.apart&&t.pressed&&t.active&&t.selected==0,"long press opens separate glass without selecting");
            check(t.up(x(t,2),y(t,2),true)==-1,"cancelled hold never selects");settle(t,0);check(!t.active&&t.selected==0,"cancel restores original highlight");
            t=tabs(vertical);t.down(0,0,x(t,0),y(t,0),0);t.step(0,0.05f,50000000L,-100,-100,true);
            check(t.glass(),"holding selected option opens it in place");
            float px=vertical?x(t,1):x(t,1)+7,py=vertical?y(t,1)+4:y(t,1);
            t.move(px,py,60000000L);for(int i=0;i<60;i++)t.step(0,1/120f,60000000L+i*8333333L,px,py,true);
            check(Math.abs((vertical?t.cy.x:t.cx.x)-(vertical?py:px))<0.5,"drag follows pointer along its axis");
            check(t.selected==0,"drag does not repeatedly save intermediate options");
            check(t.up(px,py,false)==1,"release picks the nearest option");settle(t,1);
            check(!t.active&&t.selected==1,"dragged lens settles");
            t=tabs(vertical);t.down(0,0,x(t,0),y(t,0),0);
            check(t.up(x(t,2),y(t,2),false)==2,"release includes final movement even without an intermediate frame");
            check(t.up(x(t,2),y(t,2),false)==-1,"duplicate release cannot submit twice");
            settle(t,1);
            t.down(1,1,x(t,1),y(t,1),0);t.move(10000,10000,100000000L);
            for(int i=0;i<80;i++)t.step(1,1/120f,100000000L+i*8333333L,10000,10000,true);
            check(Math.abs((vertical?t.cy.x:t.cx.x)-(vertical?y(t,2):x(t,2)))<0.5,"drag cannot escape the last option center");
            t.cancel();settle(t,1);check(!t.pressed,"cancel releases pointer ownership");
            t.down(1,1,x(t,1),y(t,1),0);t.step(1,0.05f,100000000L,0,0,false);check(!t.active&&!t.pressed,"disabled tabs drop all interaction state");
        }
        AdninGlassTabs slow=tabs(false),fast=tabs(false);
        for(int i=0;i<30;i++)slow.step(2,1/60f,i*16666667L,-100,-100,true);
        for(int i=0;i<60;i++)fast.step(2,1/120f,i*8333333L,-100,-100,true);
        check(Math.abs(slow.cx.x-fast.cx.x)<0.01,"lens motion is independent of 60/120Hz frame rate");
        System.out.println("AdninGlassTabsTest: "+checks+" checks passed; official rest, click, hold, drag, cancellation, spring rates and geometry; no GL/game/network");
    }
}
