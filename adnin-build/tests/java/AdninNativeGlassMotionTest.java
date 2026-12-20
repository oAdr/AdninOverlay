import java.awt.image.BufferedImage;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.lwjgl.opengl.*;

/** Production config rendering in an owned pbuffer; no client or user configuration. */
public final class AdninNativeGlassMotionTest {
    static int checks;
    static void check(boolean value,String description) { checks++; if(!value)throw new AssertionError(description); }
    static Field field(String name)throws Exception { return AdninUiRenderTest.field(name); }
    static float spring(Object owner,String name)throws Exception {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);
        Object value=f.get(owner);Field p=value.getClass().getDeclaredField("position");p.setAccessible(true);return p.getFloat(value);
    }
    static void background() {
        GL13.glActiveTexture(GL13.GL_TEXTURE0);GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_BLEND);GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glClearColor(0.16f,0.27f,0.2f,1);GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glBegin(GL11.GL_QUADS);
        for(int row=0;row<35;row++)for(int col=0;col<50;col++){
            float tone=(row+col)%2==0?0.12f:0.52f;
            GL11.glColor3f(tone,tone*0.8f+0.12f,tone*0.65f+0.17f);
            GL11.glVertex2f(col*16,row*16);GL11.glVertex2f(col*16+16,row*16);
            GL11.glVertex2f(col*16+16,row*16+16);GL11.glVertex2f(col*16,row*16+16);
        }GL11.glEnd();
    }
    static void frame(AdninGui4 gui,int x,int y)throws Exception{
        background();field("lastFrame").setLong(gui,System.nanoTime()-8333333L);
        gui.drawScreen(x,y,0);check(GL11.glGetError()==0,"render does not leak a GL error");
    }
    static long difference(BufferedImage a,BufferedImage b,int x,int y,int w,int h){
        long count=0;for(int py=y;py<y+h;py++)for(int px=x;px<x+w;px++)
            if(a.getRGB(px,py)!=b.getRGB(px,py))count++;return count;
    }
    public static void main(String[] args)throws Exception{
        Path out=Paths.get(args[0]);Files.createDirectories(out);
        Pbuffer pbuffer=new Pbuffer(1600,1120,new PixelFormat(),null,null);
        try{
            pbuffer.makeCurrent();GL11.glViewport(0,0,1600,1120);
            GL11.glMatrixMode(GL11.GL_PROJECTION);GL11.glLoadIdentity();GL11.glOrtho(0,800,560,0,-1,1);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);GL11.glLoadIdentity();
            AdninGui4 gui=new AdninGui4();gui.width=800;gui.height=560;gui.layoutForViewport();
            AdninUiRenderTest.prepare(gui,0,0);
            for(int i=0;i<10;i++)frame(gui,-100,-100);
            BufferedImage rest=AdninUiRenderTest.capture(1600,1120);
            field("showHypixel").setBoolean(gui,true);frame(gui,-100,-100);
            ImageIO.write(AdninUiRenderTest.capture(1600,1120),"png",out.resolve("eye-visible.png").toFile());
            field("showHypixel").setBoolean(gui,false);frame(gui,-100,-100);
            ImageIO.write(AdninUiRenderTest.capture(1600,1120),"png",out.resolve("eye-hidden.png").toFile());
            int cx=AdninUiRenderTest.number(gui,"closeCenterX"),cy=AdninUiRenderTest.number(gui,"closeCenterY");
            float peak=0;for(int i=0;i<65;i++){frame(gui,cx-4,cy-3);peak=Math.max(peak,spring(gui,"closeGrow"));}
            check(peak>1,"fixed close has elastic hover overshoot");
            BufferedImage hover=AdninUiRenderTest.capture(1600,1120);
            check(difference(rest,hover,cx*2-28,cy*2-28,56,56)>180,"close hover visibly changes size and lighting");
            ImageIO.write(hover,"png",out.resolve("fixed-close-hover.png").toFile());
            for(int i=0;i<100;i++)frame(gui,-100,-100);
            check(spring(gui,"closeGrow")==0,"close returns exactly to its resting shape");
            AdninUiRenderTest.prepare(gui,0,-10000);
            AdninProLayout.Item action=null;
            for(AdninProLayout.Item item:gui.proPage(0).items)if(item.key.equals("unload"))action=item;
            check(action!=null,"Pro Settings has its bottom action");
            int bx=AdninUiRenderTest.number(gui,"loadOutX")+action.w/2;
            int by=AdninUiRenderTest.number(gui,"loadOutY")+action.h/2;
            for(int i=0;i<60;i++)frame(gui,bx,by);
            Map<?,?> motions=(Map<?,?>)field("controlMotions").get(gui);
            boolean grown=false;for(Object motion:motions.values())grown|=spring(motion,"growX")>0.9f;
            check(grown,"stationary action button grows on pointer hover");
            check(motions.size()<=150,"per-screen animation cache is bounded");
            ImageIO.write(AdninUiRenderTest.capture(1600,1120),"png",out.resolve("action-hover.png").toFile());
            AdninLanguage.setLanguage("en");AdninUiRenderTest.prepare(gui,0,-10000);
            AdninProLayout.Item language=null;
            for(AdninProLayout.Item item:gui.proPage(0).items)if(item.key.equals("ui.language"))language=item;
            AdninGlassTabs tabs=language.tabs;
            float tx=tabs.x[0]+tabs.widths[0]/2,ty=tabs.y[0]+tabs.optionHeight()/2;
            tabs.down(0,0,tx,ty,System.nanoTime());
            for(int i=0;i<30;i++)frame(gui,-100,-100);
            check(tabs.glass()&&tabs.lensHeight()>tabs.optionHeight()*1.3,"horizontal held lens uses official swelling");
            ImageIO.write(AdninUiRenderTest.capture(1600,1120),"png",out.resolve("tabs-held.png").toFile());
            tabs.move(tabs.x[2]+tabs.widths[2]/2,ty,System.nanoTime());
            for(int i=0;i<30;i++)frame(gui,-100,-100);
            check(tabs.cx.x>tabs.x[1]+tabs.widths[1]/2,"held lens follows a drag across the language choices");
            ImageIO.write(AdninUiRenderTest.capture(1600,1120),"png",out.resolve("tabs-drag.png").toFile());
            tabs.cancel();
            AdninGlassTabs nav=(AdninGlassTabs)field("navigationTabs").get(gui);
            nav.down(0,0,nav.x[0]+nav.widths[0]/2,nav.y[0]+11,System.nanoTime());
            for(int i=0;i<30;i++)frame(gui,-100,-100);
            check(nav.glass()&&nav.lensHeight()>nav.optionHeight()*1.3,"vertical navigation uses the same lens material and expansion");
            ImageIO.write(AdninUiRenderTest.capture(1600,1120),"png",out.resolve("sidebar-held.png").toFile());
            nav.move(nav.x[0]+nav.widths[0]/2,nav.y[5]+11,System.nanoTime());
            for(int i=0;i<30;i++)frame(gui,-100,-100);
            check(nav.cy.x>nav.y[4],"navigation lens travels vertically");
            ImageIO.write(AdninUiRenderTest.capture(1600,1120),"png",out.resolve("sidebar-drag.png").toFile());
            nav.cancel();
            // A different button can be held while this row only has a hover transform.
            // Hover must not turn into a press animation on its nested switch.
            field("buttonHeld").setBoolean(gui,true);field("buttonTransform").setBoolean(gui,true);
            field("buttonTransformOwnsPress").setBoolean(gui,false);field("pressX").setInt(gui,-100);
            field("pressY").setInt(gui,-100);field("heldScope").setInt(gui,-1);
            field("frameSeconds").setFloat(gui,1/60f);
            Method toggle=AdninGui4.class.getDeclaredMethod("drawSwitch",float.class,float.class,int.class,int.class,boolean.class,boolean.class,String.class);
            toggle.setAccessible(true);
            AdninUi.begin(800,560,1,0,1);
            try{for(int i=0;i<30;i++)toggle.invoke(gui,300f,200f,28,12,false,true,"hover-only-press");}
            finally{AdninUi.end();}
            Object depth=((Map<?,?>)field("switchPresses").get(gui)).get("hover-only-press");
            Field depthPosition=depth.getClass().getDeclaredField("position");depthPosition.setAccessible(true);
            check(depthPosition.getFloat(depth)==0,"hover transform cannot borrow another button's press");
            field("buttonHeld").setBoolean(gui,false);field("buttonTransform").setBoolean(gui,false);
            AdninUiRenderTest.prepare(gui,0,-10000);
            field("glassBlurPercent").setInt(null,0);frame(gui,-100,-100);
            BufferedImage sharp=AdninUiRenderTest.capture(1600,1120);
            field("glassBlurPercent").setInt(null,100);frame(gui,-100,-100);
            BufferedImage blurred=AdninUiRenderTest.capture(1600,1120);
            check(difference(sharp,blurred,200,150,1200,800)>50000,"blur changes the native game backdrop");
            ImageIO.write(blurred,"png",out.resolve("native-glass-blur.png").toFile());
            field("glassBlurPercent").setInt(null,35);
            long[] samples=new long[240];
            for(int i=0;i<samples.length;i++){
                background();GL11.glFinish();long start=System.nanoTime();
                gui.drawScreen(cx,cy,0);GL11.glFinish();samples[i]=System.nanoTime()-start;
            }
            Arrays.sort(samples);
            String report=String.format(Locale.ROOT,
                "{\"checks\":%d,\"frames\":240,\"framebuffer\":[1600,1120],\"medianMs\":%.3f,\"p95Ms\":%.3f,\"p99Ms\":%.3f,\"liveGame\":false}",
                checks,samples[120]/1e6,samples[228]/1e6,samples[237]/1e6);
            Files.write(out.resolve("motion-performance.json"),report.getBytes("UTF-8"));System.out.println(report);
            gui.onGuiClosed();check(((Map<?,?>)field("controlMotions").get(gui)).isEmpty(),"close releases animation cache");
        }finally{try{AdninUi.dispose();}finally{pbuffer.destroy();}}
    }
}
