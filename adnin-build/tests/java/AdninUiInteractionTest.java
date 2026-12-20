import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Production Pro input handlers, owned save state; no game, network or GL. */
public final class AdninUiInteractionTest {
    static int checks;
    static AtomicReference<Properties> saves;
    static Field field(Class<?> owner,String name)throws Exception {Field f=owner.getDeclaredField(name);f.setAccessible(true);return f;}
    static Field field(String name)throws Exception{return field(AdninGui4.class,name);}
    static Object call(AdninGui4 s,String name,Class<?>[] types,Object... args)throws Exception {
        Method m=AdninGui4.class.getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(s,args);
    }
    static int num(AdninGui4 s,String name)throws Exception{return (Integer)call(s,name,new Class<?>[0]);}
    static int constant(String name)throws Exception{return field(name).getInt(null);}
    static float scale(AdninGui4 s)throws Exception{return field("uiScale").getFloat(s);}
    static int top(AdninGui4 s)throws Exception{return s.winY+constant("HEADER_H")+constant("PANEL_INSET");}
    static int left(AdninGui4 s)throws Exception{return num(s,"proContentX");}
    static int viewport(AdninGui4 s)throws Exception{return num(s,"viewportHeight");}
    static int floor(AdninGui4 s,int page)throws Exception{return Math.min(0,viewport(s)-5-s.proPage(page).height);}
    static void check(boolean b,String text){checks++;if(!b)throw new AssertionError(text);}
    static void eq(Object a,Object b,String text){check(a.equals(b),text+": expected "+a+", got "+b);}
    static AdninGui4 screen(int w,int h,int percent){AdninGui4.uiScalePercent=percent;AdninGui4 s=new AdninGui4();s.width=w;s.height=h;s.layoutForViewport();return s;}
    static void page(AdninGui4 s,int page,int scroll)throws Exception {
        s.selectedTheme=page;field("drawnTheme").setInt(s,-1);
        call(s,"setPanelScroll",new Class<?>[]{int.class,int.class},page,Math.max(floor(s,page),Math.min(0,scroll)));
    }
    static AdninProLayout.Item item(AdninGui4 s,int page,String key){
        for(AdninProLayout.Item i:s.proPage(page).items)if(i.key.equals(key))return i;
        throw new AssertionError("Missing Pro control: "+key);
    }
    static int y(AdninGui4 s,AdninProLayout.Item i)throws Exception {
        return (Integer)call(s,"proItemY",new Class<?>[]{AdninProLayout.Item.class,int.class},i,top(s)+5+num(s,"visibleScroll"));
    }
    static AdninProLayout.Item reveal(AdninGui4 s,int page,String key)throws Exception {AdninProLayout.Item i=item(s,page,key);page(s,page,40-i.y);return i;}
    static void click(AdninGui4 s,int x,int y,int button)throws Exception {
        call(s,"mouseClicked",new Class<?>[]{int.class,int.class,int.class},Math.round(x*scale(s)),Math.round((y+field("animatedYOffset").getFloat(s))*scale(s)),button);
        if(field("heldTabs").get(s)!=null)s.mouseReleased(Math.round(x*scale(s)),Math.round((y+field("animatedYOffset").getFloat(s))*scale(s)),button);
    }
    static void clickItem(AdninGui4 s,int page,String key)throws Exception {AdninProLayout.Item i=reveal(s,page,key);click(s,left(s)+i.x+8,y(s,i)+i.h/2,0);}
    static String value(AdninGui4 s,AdninProLayout.Item i)throws Exception{return (String)call(s,"proValue",new Class<?>[]{AdninProLayout.Item.class},i);}
    static void flag(String key,boolean value)throws Exception {field(key.startsWith("anticheat.")?AdninAnticheat.class:AdninGui4.class,key.startsWith("anticheat.")?key.substring(10):key).setBoolean(null,value);}
    static void key(AdninGui4 s,char c,int code)throws Exception {call(s,"keyTyped",new Class<?>[]{char.class,int.class},c,code);}
    static void drag(AdninGui4 s,int screenX)throws Exception {call(s,"proDragTo",new Class<?>[]{int.class},screenX);}
    static Map<Field,Object> snapshot(Class<?> type)throws Exception {
        Map<Field,Object> result=new LinkedHashMap<Field,Object>();
        for(Field f:type.getDeclaredFields())if(Modifier.isStatic(f.getModifiers())&&!Modifier.isFinal(f.getModifiers())) {
            f.setAccessible(true);Object v=f.get(null);if(v instanceof int[])v=((int[])v).clone();if(v instanceof boolean[])v=((boolean[])v).clone();result.put(f,v);
        }return result;
    }
    static void restore(Map<Field,Object> state)throws Exception{for(Map.Entry<Field,Object> e:state.entrySet())e.getKey().set(null,e.getValue());}
    static void geometry(AdninGui4 s)throws Exception {
        eq(620,s.winW,"fixed logical width");eq(428,s.winH,"fixed logical height");check(scale(s)>0,"positive scale");
        check(s.winX*scale(s)>=9&&s.winY*scale(s)>=9&&(s.winX+s.winW)*scale(s)<=s.width-9&&(s.winY+s.winH)*scale(s)<=s.height-9,"whole UI fits viewport");
        check(Math.abs((s.winX+s.winW/2f)*scale(s)-s.width/2f)<=0.6f,"centered window");
        check(constant("SIDEBAR_W")/(float)s.winW>0.24f,"Pro navigation width preserved");
        for(int p=0;p<7;p++){
            // Below two physical pixels per row, distinct pointer targets cannot be represented.
            if(scale(s)*22>=2){click(s,s.winX+constant("PANEL_INSET")+40,top(s)+p*24+19,0);eq(p,s.selectedTheme,"navigation selects visible row");}
            AdninProLayout layout=s.proPage(p);int end=0;
            for(AdninProLayout.Card c:layout.cards){check(c.y>=end&&c.h>0,"cards do not overlap");end=c.y+c.h;}
            for(AdninProLayout.Item i:layout.items){check(i.x>=0&&i.x+i.w<=layout.width,"no horizontal overflow: "+i.key);check(i.y>=0&&i.y+i.h<=layout.height,"control fits page: "+i.key);}
            page(s,p,-100000);int offset=num(s,"visibleScroll");eq(floor(s,p),offset,"exact page bottom reachable");
            check(top(s)+5+offset+layout.height<=top(s)+viewport(s)||offset==0,"bottom content reachable");
        }
    }
    static void toggles(AdninGui4 s)throws Exception {
        for(int p=0;p<7;p++)for(AdninProLayout.Item i:s.proPage(p).items)if(i.kind==AdninProLayout.TOGGLE){
            if(!i.gate.isEmpty()){flag(i.gate,false);String before=value(s,i);saves.set(null);clickItem(s,p,i.key);eq(before,value(s,i),"disabled child retains setting: "+i.key);check(saves.get()==null,"disabled click does not save");flag(i.gate,true);}
            boolean before=Boolean.parseBoolean(value(s,i));clickItem(s,p,i.key);eq(Boolean.toString(!before),value(s,i),"switch toggles: "+i.key);check(saves.get()!=null,"switch saves");clickItem(s,p,i.key);eq(Boolean.toString(before),value(s,i),"switch restores");
        }
        AdninGui4.chatOverlay=false;AdninGui4.chatOutputDenick=false;AdninGui4.chatOutput=false;clickItem(s,4,"chatOutputDenick");
        check(AdninGui4.chatOverlay&&AdninGui4.chatOutputDenick&&!AdninGui4.chatOutput,"denick independently enables source");eq("true",saves.get().getProperty("chat.output.denick"),"output persists");
        AdninGui4.chatOutputTags=true;AdninGui4.chatOutputTagsSelf=true;AdninGui4.chatOutputTagsTeammates=true;clickItem(s,4,"chatOutputTagsSelf");
        check(!AdninGui4.chatOutputTagsSelf&&AdninGui4.chatOutputTagsTeammates,"Self affects only Self");eq("false",saves.get().getProperty("chat.output.tags.self"),"child persists");
        clickItem(s,4,"chatOutputTags");clickItem(s,4,"chatOutputTagsSelf");clickItem(s,4,"chatOutputTags");check(!AdninGui4.chatOutputTagsSelf,"re-enable preserves child preference");
    }
    static void inputs(AdninGui4 s)throws Exception {
        for(int p=0;p<7;p++)for(AdninProLayout.Item i:s.proPage(p).items)if(i.kind==AdninProLayout.INPUT){
            i.field.set(null,"test-key");reveal(s,p,i.key);click(s,left(s)+i.x+8,y(s,i)+24,0);eq(i.inputId,field("activeInput").getInt(s),"input focus");
            key(s,'\b',14);eq("test-ke",value(s,i),"backspace edits intended setting");key(s,'\0',28);eq(0,field("activeInput").getInt(s),"Enter finishes input");
            if(i.secret){boolean before=(Boolean)call(s,"proReveal",new Class<?>[]{int.class},i.inputId);click(s,left(s)+i.x+i.w-36,y(s,i)+24,0);eq(!before,call(s,"proReveal",new Class<?>[]{int.class},i.inputId),"eye reveal");eq("test-ke",value(s,i),"eye preserves key");}
            click(s,left(s)+i.x+i.w-10,y(s,i)+24,0);eq("",value(s,i),"clear field");
        }
        AdninGui4.vegaProxy=false;AdninGui4.api_hypixel="";eq("missing-hypixel-key",AdninFeatures.statsProviderStatus(),"empty key status");
        clickItem(s,0,"vegaProxy");eq("vega-proxy",AdninFeatures.statsProviderStatus(),"source follows selection");clickItem(s,0,"vegaProxy");eq("missing-hypixel-key",AdninFeatures.statsProviderStatus(),"no hidden key restored");
    }
    static void sliders(AdninGui4 s)throws Exception {
        for(int p=0;p<7;p++)for(AdninProLayout.Item i:s.proPage(p).items)if(i.kind==AdninProLayout.SLIDER){
            reveal(s,p,i.key);if(!i.gate.isEmpty())flag(i.gate,true);int x=left(s)+i.x+i.w/2,yy=y(s,i)+30;
            click(s,x,yy,1);check(field("proDrag").get(s)==null,"right click cannot drag");click(s,x,y(s,i)+5,0);check(field("proDrag").get(s)==null,"number label cannot drag");
            click(s,x,yy,0);check(field("proDrag").get(s)==i,"track captures slider");drag(s,-10000);eq(Integer.toString(i.inverse?i.max:i.min),value(s,i),"lower displayed end: "+i.key);
            float small=scale(s);drag(s,10000);eq(Integer.toString(i.inverse?i.min:i.max),value(s,i),"upper displayed end: "+i.key);
            if(i.key.equals("ui.scalePercent"))check(scale(s)>small,"whole window resizes during drag");
            for(int n=0;n<20;n++)drag(s,10000);eq(Integer.toString(i.inverse?i.min:i.max),value(s,i),"stationary pointer does not oscillate");
            s.mouseReleased(0,0,0);check(field("proDrag").get(s)==null,"release ends slider drag");
        }AdninGui4.uiScalePercent=100;s.layoutForViewport();
    }
    static void choices(AdninGui4 s)throws Exception {
        for(int p=0;p<7;p++)for(AdninProLayout.Item i:s.proPage(p).items)if(i.kind==AdninProLayout.CHOICE){
            if(!i.gate.isEmpty())flag(i.gate,true);
            for(int n=0;n<i.values.length;n++){reveal(s,p,i.key);click(s,left(s)+i.x+(2*n+1)*i.w/(2*i.values.length),y(s,i)+27,0);eq(i.values[n],value(s,i),"segment changes its setting");}
        }
        for(String lang:new String[]{"zh_CN","zh_TW"}){AdninLanguage.setLanguage(lang);for(String label:new String[]{"Settings","Party Chat Output","Tag Output Filters","Include Self","Include Teammates"})check(!label.equals(AdninLanguage.text(label)),"localized Pro label: "+label);}
        AdninLanguage.setLanguage("en");
    }
    static void columns(AdninGui4 s)throws Exception {
        AdninGui4.setOverlayGamemodeEdit("bedwars");AdninGui4.setOverlayColumnsFromConfig("name,hp,stars,fkdr,urchin");
        int[] before=(int[])call(s,"getOverlaySortedIndexes",new Class<?>[0]);call(s,"advanceColumnRows",new Class<?>[]{int[].class,float.class},before,0f);
        AdninProLayout.Item first=null,second=null;for(AdninProLayout.Item i:s.proPage(3).items)if(i.kind==AdninProLayout.COLUMN){if(i.index==before[0])first=i;if(i.index==before[1])second=i;}
        check(first!=null&&second!=null,"column rows present");page(s,3,40-first.y);int y0=y(s,first),y1=y(s,second),x=left(s)+first.x;
        boolean enabled=AdninGui4.overlayColumnEnabled[first.index];click(s,x+8,y0+14,0);eq(!enabled,AdninGui4.overlayColumnEnabled[first.index],"column toggle independent");click(s,x+8,y0+14,0);saves.set(null);
        click(s,x+first.w-27,y0+14,0);check(saves.get()==null,"top row cannot move beyond top");click(s,x+first.w-9,y0+14,0);
        int[] swapped=(int[])call(s,"getOverlaySortedIndexes",new Class<?>[0]);eq(before[1],swapped[0],"down swaps adjacent rows");eq(before[0],swapped[1],"first row down");check(saves.get()!=null,"reorder saves");
        eq("name,hp,fkdr,stars,urchin",saves.get().getProperty("overlayColumnsBedwars"),"saved order updates immediately");
        eq(y0,y(s,first),"down row starts at old position");eq(y1,y(s,second),"up row starts at old position");
        call(s,"advanceColumnRows",new Class<?>[]{int[].class,float.class},swapped,0.04f);check(y(s,first)>y0&&y(s,first)<y1&&y(s,second)>y0&&y(s,second)<y1,"rows move continuously both ways");
        for(int n=0;n<50;n++)call(s,"advanceColumnRows",new Class<?>[]{int[].class,float.class},swapped,0.016f);eq(y1,y(s,first),"row settles");eq(y0,y(s,second),"other row settles");
        click(s,x+first.w-27,y(s,first)+14,0);check(Arrays.equals(before,(int[])call(s,"getOverlaySortedIndexes",new Class<?>[0])),"up click at moved row reverses order");
    }
    static void clippedAndActions(AdninGui4 s)throws Exception {
        AdninProLayout.Item i=item(s,1,"anticheat.enabled");page(s,1,-i.y-14);AdninAnticheat.enabled=false;saves.set(null);
        click(s,left(s)+i.x+8,top(s)-3,0);check(!AdninAnticheat.enabled&&saves.get()==null,"clipped switch cannot activate outside viewport");click(s,left(s)+i.x+8,top(s)+10,0);check(AdninAnticheat.enabled,"visible clipped switch works");
        AdninProLayout.Item unload=item(s,0,"unload");page(s,0,0);check(!(Boolean)call(s,"hitLoadOut",new Class<?>[]{int.class,int.class},left(s)+unload.x+10,y(s,unload)+10),"offscreen unload cannot activate");
        clickItem(s,0,"unload");check(field("loadOutPressed").getBoolean(s),"Settings bottom action captures press");s.mouseReleased(0,0,0);check(!field("loadOutPressed").getBoolean(s),"outside release cancels unload");
        AdninGui4.sessionStatsResetPending=false;clickItem(s,5,"resetSession");check(AdninGui4.sessionStatsResetPending,"Session action reachable");
    }
    static void closing(AdninGui4 s)throws Exception {
        int x=num(s,"closeCenterX"),y=num(s,"closeCenterY");click(s,x,y,1);eq(0L,field("closingAt").getLong(s),"right click cannot close");
        check(!(Boolean)call(s,"hitClose",new Class<?>[]{int.class,int.class},x+9,y+9),"circular close hitbox");click(s,x,y,0);long at=field("closingAt").getLong(s);check(at!=0,"close animation starts");
        AdninGui4.api_hypixel="test-key";field("activeInput").setInt(s,1);int selected=s.selectedTheme;Properties saved=saves.get();key(s,'\b',14);eq("test-key",AdninGui4.api_hypixel,"closing freezes editing");
        click(s,s.winX+25,top(s)+11,0);eq(selected,s.selectedTheme,"closing freezes navigation");click(s,x,y,0);eq(at,field("closingAt").getLong(s),"close timer does not restart");check(saves.get()==saved,"closing input never saves");
    }
    static void settings()throws Exception {
        Properties p=new Properties();AdninGui4.uiScalePercent=140;AdninGui4.saveUiSettings(p);AdninGui4.uiScalePercent=70;AdninGui4.loadUiSettings(p);eq(140,AdninGui4.uiScalePercent,"scale roundtrip");
        for(String invalid:new String[]{"NaN","100.1",""}){p.setProperty("ui.scalePercent",invalid);AdninGui4.loadUiSettings(p);eq(100,AdninGui4.uiScalePercent,"invalid scale defaults");}
        p.setProperty("ui.scalePercent","-3");AdninGui4.loadUiSettings(p);eq(10,AdninGui4.uiScalePercent,"minimum scale clamp");p.setProperty("ui.scalePercent","9999");AdninGui4.loadUiSettings(p);eq(140,AdninGui4.uiScalePercent,"maximum scale clamp");
    }
    @SuppressWarnings("unchecked") public static void main(String[] args)throws Exception {
        Map<Field,Object> original=snapshot(AdninGui4.class),ac=snapshot(AdninAnticheat.class);Field initialized=field(AdninFeatures.class,"initialized"),saveAt=field(AdninFeatures.class,"saveAt");
        boolean wasInitialized=initialized.getBoolean(null);long wasSaveAt=saveAt.getLong(null);String language=AdninLanguage.getLanguage();saves=(AtomicReference<Properties>)field(AdninFeatures.class,"pendingSave").get(null);Properties pending=saves.get();
        check(!wasInitialized&&field(AdninFeatures.class,"settingsPath").get(null)==null,"owned fixture has no personal settings");initialized.setBoolean(null,true);
        try{
            settings();for(int[] size:new int[][]{{1280,800},{800,560},{320,180}})for(int percent:new int[]{10,70,100,140}){
                AdninGui4 s=screen(size[0],size[1],percent);geometry(s);if(percent>10){toggles(s);inputs(s);clippedAndActions(s);closing(s);}
            }
            for(int[] size:new int[][]{{1280,800},{320,180}}){AdninGui4 s=screen(size[0],size[1],100);sliders(s);choices(s);columns(s);}
            AdninGui4 tiny=screen(800,560,10);AdninProLayout.Item i=reveal(tiny,0,"ui.scalePercent");click(tiny,left(tiny)+i.x+2,y(tiny,i)+30,0);check(field("proDrag").get(tiny)==i,"10% slider can capture pointer");drag(tiny,10000);eq(140,AdninGui4.uiScalePercent,"10% can return to readable size");
            check(field(AdninFeatures.class,"settingsPath").get(null)==null&&field(AdninFeatures.class,"world").get(null)==null,"no settings or game world acquired");check(((Collection<?>)field(AdninFeatures.class,"requests").get(null)).isEmpty(),"no API work queued");
            System.out.println("AdninUiInteractionTest: "+checks+" checks passed; Pro geometry, seven pages, switches, inputs, sliders, languages, reorder persistence/motion, clipping and actions; no game/network/GL");
        }finally{restore(original);restore(ac);AdninLanguage.setLanguage(language);saves.set(pending);saveAt.setLong(null,wasSaveAt);initialized.setBoolean(null,wasInitialized);}
    }
}
