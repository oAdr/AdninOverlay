/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.gui.GuiIngame
 */
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.settings.KeyBinding;

public class AdninIngameGui
extends GuiIngame {
    private final Minecraft mcInstance;
    /*
     * Forge replaces GuiIngame with GuiIngameForge. Keep that original
     * instance as a delegate so Forge's RenderGameOverlayEvent and HUD
     * extensions still run when the compatibility wrapper is installed.
     * Reflection keeps this source independent of the Forge API and also
     * tolerates the obfuscated field name after compatibility remapping.
     */
    private final GuiIngame originalGui;
    private final boolean forgeGui;
    private static final Runnable SESSION_STATS_TICK = new Runnable() {
        @Override public void run() { AdninIngameGui.nativeSessionStatsTick(); }
    };

    public AdninIngameGui(Minecraft minecraft) {
        super(minecraft);
        this.mcInstance = minecraft;
        this.originalGui = findOriginalGui(minecraft);
        this.forgeGui = originalGui != null
                && "net.minecraftforge.client.GuiIngameForge".equals(originalGui.getClass().getName());
    }

    private static GuiIngame findOriginalGui(Minecraft minecraft) {
        if (minecraft == null) return null;
        try {
            for (Field field : Minecraft.class.getDeclaredFields()) {
                if (!GuiIngame.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                final Object value = field.get(minecraft);
                if (value instanceof GuiIngame && value != minecraft) return (GuiIngame)value;
            }
        } catch (IllegalAccessException | RuntimeException ignored) { }
        return null;
    }

    @Override public void updateTick() {
        if (forgeGui) originalGui.updateTick();
        else super.updateTick();
        AdninGameModules.gameTick(this.mcInstance);
    }

    public void renderGameOverlay(float f) {
        if (forgeGui) originalGui.renderGameOverlay(f);
        else super.renderGameOverlay(f);
        AdninGameModules.tick(this.mcInstance);
        AdninGameModules.drawSessionHud(this.mcInstance, SESSION_STATS_TICK);
    }

    // BEGIN LUNAR HUD BRIDGE
    private Object tabGlassWorld;

    // Lunar calls this bridge on the world framebuffer ahead of its cached HUD.
    public void bridge$renderTooltip$v1_8(ScaledResolution resolution, float partialTicks) {
        super.renderTooltip(resolution, partialTicks);
        if (tabGlassWorld != mcInstance.theWorld) {
            tabGlassWorld = mcInstance.theWorld;
            AdninTabOverlayNative.clearDeferredGlass();
        }
        boolean visible = false;
        if (!AdninGameModules.isStopped() && AdninGui4.tabOverlay && AdninTabOverlayNative.enabled && tabGlassWorld != null
                && !mcInstance.gameSettings.hideGUI && LunarTabKey.test != null) {
            try {
                visible = Boolean.TRUE.equals(LunarTabKey.test.invoke(this, mcInstance.gameSettings.keyBindPlayerList));
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                // Keep the cache's original inline glass when Lunar changes this bridge.
            }
        }
        AdninTabOverlayNative.drawDeferredGlass(visible);
    }

    private static final class LunarTabKey {
        static final Method test = find();

        private static Method find() {
            try {
                for (Method method : GuiIngame.class.getDeclaredMethods()) {
                    if (!method.getName().endsWith("$lunar$isTabKeyDown") || method.getReturnType() != boolean.class) continue;
                    Class<?>[] parameters = method.getParameterTypes();
                    if (parameters.length == 1 && parameters[0] == KeyBinding.class) {
                        method.setAccessible(true);
                        return method;
                    }
                }
            } catch (RuntimeException | LinkageError unavailable) { }
            return null;
        }
    }
    // END LUNAR HUD BRIDGE

    private static native void nativeSessionStatsTick();
}
