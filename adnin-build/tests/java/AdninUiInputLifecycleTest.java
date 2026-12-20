import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Properties;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

/** Actual Gui4 bytecode with owned input, save and renderer-boundary fixtures. */
public final class AdninUiInputLifecycleTest {
    private static int checks;

    private static Field field(String name) throws Exception {
        Field result = AdninGui4.class.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static void key(AdninGui4 screen, int key) throws Exception {
        Method method = AdninGui4.class.getDeclaredMethod("keyTyped", char.class, int.class);
        method.setAccessible(true);
        method.invoke(screen, '\0', key);
    }

    private static void release(AdninGui4 screen, int button) throws Exception {
        Method method = AdninGui4.class.getDeclaredMethod("mouseReleased", int.class, int.class, int.class);
        method.setAccessible(true);
        method.invoke(screen, 0, 0, button);
    }

    private static AdninGui4 screen(int panel) {
        AdninGui4 screen = openScreen();
        screen.selectedTheme = panel;
        return screen;
    }

    private static AdninGui4 openScreen() {
        AdninGui4 screen = new AdninGui4();
        screen.width = 800; screen.height = 560;
        screen.initGui();
        return screen;
    }

    private static void rememberConfigView() throws Exception {
        AdninGui4.loadUiSettings(new Properties());
        AdninGui4 first = openScreen();
        check(first.selectedTheme == 1, "Older settings keep the default page");
        first.selectedTheme = 3;
        field("drawnTheme").setInt(first, 3);
        field("visualScroll").setDouble(first, -40);
        field("overlayScroll").setInt(first, -75);
        field("utilsScroll").setInt(first, -50);
        first.onGuiClosed();

        AdninGui4 reopened = openScreen();
        check(reopened.selectedTheme == 3, "New screen restores the previous page");
        check(field("overlayScroll").getInt(reopened) == -40, "Reopen restores the visible scroll position");
        check(field("utilsScroll").getInt(reopened) == -50, "Reopen remembers scroll on the other pages");

        reopened.selectedTheme = 2;
        reopened.width = 640;
        reopened.initGui();
        check(reopened.selectedTheme == 2, "Resizing does not replace the current page");
        reopened.onGuiClosed();

        Properties saved = new Properties();
        AdninGui4.saveUiSettings(saved);
        AdninGui4.loadUiSettings(new Properties());
        AdninGui4.loadUiSettings(saved);
        AdninGui4 restored = openScreen();
        check(restored.selectedTheme == 2, "Saved settings reload the page from the latest close");
        check(field("overlayScroll").getInt(restored) == -40, "Saved settings reload per-page positions");
        restored.onGuiClosed();

        saved.setProperty("ui.configPage", "-1");
        saved.setProperty("ui.configScroll.1", "123");
        saved.setProperty("ui.configScroll.3", "-2147483648");
        AdninGui4.loadUiSettings(saved);
        AdninGui4 invalid = openScreen();
        int overlayScroll = field("overlayScroll").getInt(invalid);
        check(invalid.selectedTheme == 1, "An obsolete page falls back to the default");
        check(field("anticheatScroll").getInt(invalid) == 0, "Positive scroll falls back to the top");
        check(overlayScroll <= 0 && overlayScroll > -1000, "Stale scroll is clamped to the current panel height");
        invalid.onGuiClosed();
    }

    private static void dragging(AdninGui4 screen) throws Exception {
        for (AdninProLayout.Item item : screen.proPage(0).items)
            if (item.key.equals("ui.scalePercent")) field("proDrag").set(screen,item);
        field("draggingUiScale").setBoolean(screen, true);
        field("draggingHitboxSlider").setBoolean(screen, true);
        field("hitboxSliderTrackX").setInt(screen, 350);
        field("hitboxSliderTrackW").setInt(screen, 250);
    }

    private static void noDrag(AdninGui4 screen, String context) throws Exception {
        check(field("proDrag").get(screen)==null, context + ": Pro slider capture cleared");
        check(!field("draggingUiScale").getBoolean(screen), context + ": UI scale drag cleared");
        check(!field("draggingHitboxSlider").getBoolean(screen), context + ": hitbox drag cleared");
        check(field("hitboxSliderTrackX").getInt(screen) == 0
            && field("hitboxSliderTrackW").getInt(screen) == 0, context + ": old track geometry cleared");
    }

    private static void drawBeforeRenderer(AdninGui4 screen, int x) throws Exception {
        // Keep the fade in its active interval without using sleep or a game.
        if (field("closingAt").getLong(screen) != 0)
            field("closingAt").setLong(screen, System.nanoTime());
        try {
            screen.drawScreen(x, 100, 0);
            throw new AssertionError("Expected owned renderer boundary");
        } catch (AdninUi.RenderBoundary expected) { }
    }

    private static void closingAndResize() throws Exception {
        Keyboard.reset(false); Mouse.down = true; AdninGui4.uiScalePercent = 100;
        AdninGui4 scale = screen(0);
        // Preload bytecode before the timing-sensitive close path.
        drawBeforeRenderer(scale, 100);
        dragging(scale); field("activeInput").setInt(scale, 1);
        key(scale, 1);
        check(field("closingAt").getLong(scale) != 0, "Escape starts the close animation");
        check(field("activeInput").getInt(scale) == 0, "Escape clears text focus");
        noDrag(scale, "Escape");
        AdninFeatures.saves = 0;
        drawBeforeRenderer(scale, 900);
        check(AdninGui4.uiScalePercent == 100 && AdninFeatures.saves == 0,
            "closing UI scale cannot move or save while left button stays down");
        dragging(scale);
        drawBeforeRenderer(scale, 900);
        check(AdninGui4.uiScalePercent == 100 && AdninFeatures.saves == 0,
            "draw path itself rejects a stale scale drag after close begins");

        long closing = field("closingAt").getLong(scale);
        long opened = field("openedAt").getLong(scale);
        for (int i = 0; i < 4; i++) {
            dragging(scale);
            scale.width = i % 2 == 0 ? 320 : 800;
            scale.height = i % 2 == 0 ? 180 : 560;
            scale.initGui();
            check(field("closingAt").getLong(scale) == closing, "F11/resize preserves pending close");
            check(field("openedAt").getLong(scale) == opened, "F11/resize does not replay opening fade");
            noDrag(scale, "F11/resize");
        }
        scale.onGuiClosed();
        check(!Keyboard.repeat, "close after repeated resize restores original repeat state");
        noDrag(scale, "closed screen");
        check(field("openedAt").getLong(scale) == 0 && field("closingAt").getLong(scale) == 0,
            "closed instance can reopen with fresh animation state");
        scale.initGui();
        check(field("openedAt").getLong(scale) != 0 && field("closingAt").getLong(scale) == 0,
            "reopening the same instance does not inherit a pending close");
        scale.onGuiClosed();

        AdninGui4 hitbox = screen(2);
        AdninGui4.coloredHitboxes = true; AdninGui4.hitboxThickness = 1;
        dragging(hitbox); key(hitbox, 1); drawBeforeRenderer(hitbox, 900);
        check(AdninGui4.hitboxThickness == 1, "closing hitbox drag cannot change thickness");
        dragging(hitbox); drawBeforeRenderer(hitbox, 900);
        check(AdninGui4.hitboxThickness == 1, "draw rejects a stale hitbox drag during fade");
        hitbox.onGuiClosed();

        AdninGui4 released = screen(2);
        dragging(released); release(released, 1);
        check(field("draggingHitboxSlider").getBoolean(released), "right release does not end left drag");
        release(released, 0); noDrag(released, "left release");
        // Poll state can lag behind an actual release event; the event still wins.
        Mouse.down = true; AdninGui4.hitboxThickness = 1;
        drawBeforeRenderer(released, 900);
        check(AdninGui4.hitboxThickness == 1, "released slider cannot restart from stale button polling");
        released.onGuiClosed();
    }

    private static void repeatOwnership() throws Exception {
        for (boolean original : new boolean[]{false, true}) {
            Keyboard.reset(original);
            AdninGui4 first = screen(0);
            check(Keyboard.repeat, "own menu enables repeated editing keys");
            check(field("keyboardRepeatCaptured").getBoolean(first), "original repeat state captured");
            for (int i = 0; i < 5; i++) first.initGui();
            check(field("keyboardRepeatBefore").getBoolean(first) == original,
                "resize never replaces prior owner's repeat state");
            dragging(first); field("activeInput").setInt(first, 1);
            first.onGuiClosed();
            check(Keyboard.repeat == original, "screen switch restores prior repeat state");
            check(field("activeInput").getInt(first) == 0, "screen switch clears input focus");
            noDrag(first, "screen switch");
            int setters = Keyboard.setters;
            first.onGuiClosed();
            check(Keyboard.setters == setters, "duplicate close never overwrites next owner's input state");
            AdninGui4 second = screen(2);
            check(Keyboard.repeat, "next owned screen acquires repeat input");
            second.onGuiClosed();
            check(Keyboard.repeat == original, "next owned screen restores same external state");
        }

        Keyboard.reset(false); Keyboard.created = false;
        AdninGui4 absent = screen(0);
        check(!field("keyboardRepeatCaptured").getBoolean(absent), "missing device is not captured");
        absent.onGuiClosed();
        check(Keyboard.setters == 0, "missing device never receives a repeat API call");
        absent.initGui(); Keyboard.created = true; absent.initGui();
        check(Keyboard.repeat, "a later available device can acquire repeat safely");
        absent.onGuiClosed(); check(!Keyboard.repeat, "late device state restored");

        for (String operation : new String[]{"created", "read", "write"}) {
            for (boolean linkage : new boolean[]{false, true}) {
                Keyboard.reset(false); Keyboard.failure = operation; Keyboard.linkageFailure = linkage;
                AdninGui4 failed = screen(0);
                Keyboard.failure = "";
                failed.onGuiClosed();
                check(!Keyboard.repeat, "failed " + operation + " cannot leak repeat enablement");
                check(!field("keyboardRepeatCaptured").getBoolean(failed), "failed init ownership released");
            }
        }
        for (boolean linkage : new boolean[]{false, true}) {
            Keyboard.reset(false); AdninGui4 failedClose = screen(0);
            Keyboard.failure = "write"; Keyboard.linkageFailure = linkage;
            failedClose.onGuiClosed();
            check(!field("keyboardRepeatCaptured").getBoolean(failedClose), "failed close drops old ownership");
            Keyboard.failure = "";
        }
        for (int fault : new int[]{1, 2}) {
            Keyboard.reset(false); AdninGui4 failedGl = screen(0);
            AdninUi.releaseFailure = fault; failedGl.onGuiClosed();
            check(!Keyboard.repeat, "renderer cleanup fault still restores keyboard state");
        }
    }

    private static void enterKeys() throws Exception {
        for (int key : new int[]{28, Keyboard.KEY_NUMPADENTER}) {
            Keyboard.reset(false); AdninGui4 s = screen(2);
            field("activeInput").setInt(s, 4); AdninGui4.gl_message = "owned fixture";
            key(s, key);
            check(field("activeInput").getInt(s) == 0, "both Enter keys finish text input");
            check(AdninGui4.gl_message.equals("owned fixture"), "Enter preserves the input text");
            check(field("closingAt").getLong(s) == 0, "Enter does not close the menu");
            s.onGuiClosed();
        }
    }

    private static void commaInput() throws Exception {
        Keyboard.reset(false);AdninGui4 s=screen(1);
        field("activeInput").setInt(s,10);AdninAnticheat.ignoredPlayers="Alice";
        Method edit=AdninGui4.class.getDeclaredMethod("keyTyped",char.class,int.class);edit.setAccessible(true);
        edit.invoke(s,',',51);edit.invoke(s,'B',48);
        check(AdninAnticheat.ignoredPlayers.equals("Alice,B"),"ignored-player input preserves commas while editing");
        s.onGuiClosed();
    }

    private static void drawAt(AdninGui4 s,int[] point) {
        try { s.drawScreen(point[0],point[1],0); throw new AssertionError("Expected renderer boundary"); }
        catch (AdninUi.RenderBoundary expected) { }
    }
    private static int[] physical(AdninGui4 s,float x,float y) throws Exception {
        float scale=field("uiScale").getFloat(s);
        return new int[]{Math.round(x*scale),Math.round((y+field("animatedYOffset").getFloat(s))*scale)};
    }
    private static int[] tabPoint(AdninGui4 s,int option) throws Exception {
        AdninGlassTabs tabs=(AdninGlassTabs)field("navigationTabs").get(s);
        return physical(s,s.winX+field("PANEL_INSET").getInt(null)+tabs.x[option]+tabs.widths[option]/2,
            s.winY+field("HEADER_H").getInt(null)+field("PANEL_INSET").getInt(null)+5+tabs.y[option]+tabs.optionHeight()/2);
    }
    private static void tabsReleaseOrdering() throws Exception {
        Keyboard.reset(false);Mouse.down=true;AdninGui4.uiScalePercent=100;
        AdninGui4 s=screen(0);field("openedAt").setLong(s,System.nanoTime()-1000000000L);
        int[] target=tabPoint(s,4);
        s.mouseClicked(target[0],target[1],0);drawAt(s,target);
        Mouse.down=false;drawAt(s,target); // Render observes the release before the GUI event.
        check(s.selectedTheme==4,"polled release commits navigation before delayed mouseReleased");
        s.mouseReleased(target[0],target[1],0);
        check(s.selectedTheme==4&&field("heldTabs").get(s)==null,"delayed release cannot revert or repeat selection");
        s.onGuiClosed();
    }
    private static Object call(AdninGui4 s,String name,Class<?>[] types,Object... args)throws Exception {
        Method m=AdninGui4.class.getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(s,args);
    }
    private static AdninProLayout.Item choice(AdninGui4 s,String key)throws Exception {
        for(AdninProLayout.Item item:s.proPage(s.selectedTheme).items)if(item.key.equals(key)){
            int scroll=Math.max(Math.min(0,(Integer)call(s,"viewportHeight",new Class<?>[0])-5-s.proPage(s.selectedTheme).height),Math.min(0,100-item.y));
            call(s,"setPanelScroll",new Class<?>[]{int.class,int.class},s.selectedTheme,scroll);
            field("visualScroll").setDouble(s,scroll);field("drawnTheme").setInt(s,s.selectedTheme);
            return item;
        }throw new AssertionError(key);
    }
    private static int[] choicePoint(AdninGui4 s,AdninProLayout.Item item,int option)throws Exception {
        AdninGlassTabs tabs=item.tabs;
        return physical(s,(Integer)call(s,"proContentX",new Class<?>[0])+item.x+tabs.x[option]+tabs.widths[option]/2,
            s.winY+field("HEADER_H").getInt(null)+field("PANEL_INSET").getInt(null)+5+(float)field("visualScroll").getDouble(s)
            +item.y+16+tabs.y[option]+tabs.optionHeight()/2);
    }
    private static void tabsGestures()throws Exception {
        for(int percent:new int[]{70,100,140})for(boolean eventFirst:new boolean[]{false,true}){
            Mouse.created=Mouse.down=true;org.lwjgl.opengl.Display.active=true;AdninGui4.uiScalePercent=percent;
            AdninGui4 s=screen(0);field("openedAt").setLong(s,System.nanoTime()-1000000000L);
            int[] start=tabPoint(s,0),target=tabPoint(s,6);
            s.mouseClicked(start[0],start[1],0);drawAt(s,target);
            if(eventFirst)s.mouseReleased(target[0],target[1],0);else Mouse.down=false;
            drawAt(s,target);
            check(s.selectedTheme==6,"navigation drag commits for either release order at "+percent+"%");
            Mouse.down=false;s.mouseReleased(target[0],target[1],0);drawAt(s,target);
            check(s.selectedTheme==6,"later frame/event preserves dragged navigation");
            Mouse.down=true;start=tabPoint(s,6);target=tabPoint(s,1);
            s.mouseClicked(start[0],start[1],0);s.mouseReleased(target[0],target[1],0);
            check(s.selectedTheme==1,"fast navigation drag works without a rendered intermediate frame");
            s.onGuiClosed();

            for(String key:new String[]{"ui.language","overlayResourceLocation","overlayGamemodeEdit"}){
                int page=key.equals("ui.language")?0:key.equals("overlayResourceLocation")?2:3;
                AdninLanguage.setLanguage("en");AdninGui4.overlayResourceLocation="tab";
                AdninGui4.overlayResourceHeader=true;AdninGui4.setOverlayGamemodeEdit("bedwars");
                s=screen(page);field("openedAt").setLong(s,System.nanoTime()-1000000000L);
                AdninProLayout.Item item=choice(s,key);
                start=choicePoint(s,item,0);target=choicePoint(s,item,1);
                Mouse.down=true;s.mouseClicked(target[0],target[1],0);drawAt(s,target);
                AdninFeatures.saves=0;
                if(eventFirst)s.mouseReleased(target[0],target[1],0);else Mouse.down=false;
                drawAt(s,target);
                check(item.values[1].equals(call(s,"proValue",new Class<?>[]{AdninProLayout.Item.class},item)),key+" click commits for both event orders");
                int saves=AdninFeatures.saves;
                s.mouseReleased(target[0],target[1],0);drawAt(s,target);
                check(saves>0&&saves==AdninFeatures.saves,key+" committed once, without duplicate saves");
                item=choice(s,key);start=choicePoint(s,item,1);target=choicePoint(s,item,0);
                Mouse.down=true;s.mouseClicked(start[0],start[1],0);s.mouseReleased(target[0],target[1],0);
                check(item.values[0].equals(call(s,"proValue",new Class<?>[]{AdninProLayout.Item.class},item)),key+" fast drag selects on release");
                s.onGuiClosed();
            }
        }
        AdninGui4.uiScalePercent=100;Mouse.down=true;
        AdninGui4 s=screen(0);field("openedAt").setLong(s,System.nanoTime()-1000000000L);
        int[] target=tabPoint(s,3);s.mouseClicked(target[0],target[1],0);
        org.lwjgl.opengl.Display.active=false;drawAt(s,target);
        org.lwjgl.opengl.Display.active=true;Mouse.down=false;s.mouseReleased(target[0],target[1],0);
        check(s.selectedTheme==0&&field("heldTabs").get(s)==null,"focus loss cancels instead of committing");
        Mouse.down=true;s.mouseClicked(target[0],target[1],0);s.initGui();s.mouseReleased(target[0],target[1],0);
        check(s.selectedTheme==0,"resize cancels captured selection");
        Mouse.down=true;s.mouseClicked(target[0],target[1],0);key(s,1);s.mouseReleased(target[0],target[1],0);
        check(s.selectedTheme==0,"Escape cancels captured selection");s.onGuiClosed();
        Mouse.created=Mouse.down=true;org.lwjgl.opengl.Display.active=true;
    }
    public static void main(String[] args) throws Exception {
        rememberConfigView(); closingAndResize(); repeatOwnership(); enterKeys(); commaInput();tabsReleaseOrdering();tabsGestures();
        System.out.println("AdninUiInputLifecycleTest: " + checks
            + " checks passed; production Gui4 draw/key/release/init/close paths;"
            + " owned input and renderer boundary; no game, GL, config, API, network or native payload");
    }
}
