/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.gui.GuiIngame
 *  net.minecraft.client.gui.GuiPlayerTabOverlay
 *  net.minecraft.scoreboard.ScoreObjective
 *  net.minecraft.scoreboard.Scoreboard
 */
import java.nio.FloatBuffer;
import java.lang.reflect.Field;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.GuiPlayerTabOverlay;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GLContext;

public class AdninTabOverlayNative
extends GuiPlayerTabOverlay {
    public static boolean enabled = true;

    public AdninTabOverlayNative(Minecraft minecraft, GuiIngame guiIngame) {
        super(minecraft, guiIngame);
    }

    public void renderPlayerlist(int n, Scoreboard scoreboard, ScoreObjective scoreObjective) {
        if (!enabled || AdninGameModules.isStopped()) {
            super.renderPlayerlist(n, scoreboard, scoreObjective);
            return;
        }
        AdninTabOverlayNative.nativeRenderCustomTab();
    }

    private static native void nativeRenderCustomTab();

    private static final float TOP_MARGIN = 8f;
    private static final float SIDE_INSET = 6f;
    private static final float TOP_INSET = 5f;
    private static final float BOTTOM_INSET = 6f;
    private static final int NEUTRAL_TINT = 0x202020;
    private static final int LEGACY_DEFAULT_TINT = 0x0F1316;
    private static final Field MAIN_FRAMEBUFFER = mainFramebufferField();
    private static final FloatBuffer PROJECTION = BufferUtils.createFloatBuffer(16);
    private static final ThreadLocal<Boolean> TRANSFORM = new ThreadLocal<Boolean>();
    private static final long FRAME_HOOK_TIMEOUT = 250_000_000L;
    private static long lastFrameHook;
    private static int liveWorldFramebuffer;
    private static float worldProjectionX, worldProjectionY;
    private static float cachedScreenWidth, cachedScreenHeight, cachedWidth, cachedHeight, cachedScale;

    // The caller supplies the actual native background bounds after layout.
    // Draw glass in screen coordinates before transforming native text and cells.
    static int beginGlass(int x, int y, int right, int bottom) {
        if (right <= x || bottom <= y || TRANSFORM.get() != null) return 0;
        PROJECTION.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, PROJECTION);
        if (!isGuiProjection()) return 0;
        float screenWidth = 2 / PROJECTION.get(0), screenHeight = -2 / PROJECTION.get(5);
        float width = right - x, height = bottom - y;
        float scale = fitScale(screenWidth, screenHeight, width, height, AdninGui4.overlayTabScale);
        if (!(scale > 0)) return 0;
        float left = (screenWidth - width * scale) / 2;
        if (shouldDeferGlass(screenWidth, screenHeight)) {
            cachedScreenWidth = screenWidth;
            cachedScreenHeight = screenHeight;
            cachedWidth = width;
            cachedHeight = height;
            cachedScale = scale;
        } else {
            clearDeferredGlass();
            drawGlass(screenWidth, screenHeight, width, height, scale);
        }
        // Match the native background's Gui.drawRect postcondition before
        // sending the remaining HUD draws through Minecraft's cached renderer.
        // A zero-area rectangle updates that state without writing any pixels.
        int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        try {
            Gui.drawRect(0, 0, 0, 0, 0);
        } finally {
            if (activeTexture != GL13.GL_TEXTURE0) GlStateManager.setActiveTexture(activeTexture);
        }
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glTranslatef(left - x * scale, TOP_MARGIN + (TOP_INSET - y) * scale, 0);
        GL11.glScalef(scale, scale, 1);
        GL11.glMatrixMode(matrixMode);
        TRANSFORM.set(Boolean.TRUE);
        return 1;
    }

    private static boolean isGuiProjection() {
        return PROJECTION.get(0) > 0 && PROJECTION.get(5) < 0 && PROJECTION.get(15) == 1
            && Math.abs(PROJECTION.get(12) + 1) < 0.001f && Math.abs(PROJECTION.get(13) - 1) < 0.001f;
    }

    private static boolean matchesScreen(float screenWidth, float screenHeight) {
        return Math.abs(worldProjectionX * screenWidth - 2) < 0.002f
            && Math.abs(worldProjectionY * screenHeight + 2) < 0.002f;
    }

    private static boolean shouldDeferGlass(float screenWidth, float screenHeight) {
        if (liveWorldFramebuffer == 0 || System.nanoTime() - lastFrameHook > FRAME_HOOK_TIMEOUT) return false;
        if (!matchesScreen(screenWidth, screenHeight)) return false;
        int target = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        return target != 0 && target != liveWorldFramebuffer;
    }

    /** Runs on the world target before Lunar draws its cached HUD texture. */
    static void drawDeferredGlass(boolean visible) {
        if (!visible) {
            clearDeferredGlass();
            return;
        }
        int framebuffer = sceneFramebuffer();
        if (framebuffer == 0 || GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) != framebuffer) {
            clearDeferredGlass();
            return;
        }
        PROJECTION.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, PROJECTION);
        if (!isGuiProjection()) {
            clearDeferredGlass();
            return;
        }
        worldProjectionX = PROJECTION.get(0);
        worldProjectionY = PROJECTION.get(5);
        if (liveWorldFramebuffer != framebuffer || !matchesScreen(cachedScreenWidth, cachedScreenHeight)) cachedWidth = 0;
        liveWorldFramebuffer = framebuffer;
        lastFrameHook = System.nanoTime();
        if (cachedWidth <= 0) return;
        drawGlass(cachedScreenWidth, cachedScreenHeight, cachedWidth, cachedHeight, cachedScale);
    }

    static void clearDeferredGlass() {
        liveWorldFramebuffer = 0;
        cachedWidth = 0;
    }

    private static void drawGlass(float screenWidth, float screenHeight, float width, float height, float scale) {
        int opacity = Math.max(0, Math.min(100, AdninGui4.overlayOpacity));
        if (opacity == 0) return;
        int blur = Math.max(0, Math.min(100, AdninGui4.overlayTabBlur));
        // Give the roster a matching inset on either side of the glass contour.
        float glassWidth = (width + 2 * SIDE_INSET) * scale;
        float glassHeight = (height + TOP_INSET + BOTTOM_INSET) * scale;
        float left = (screenWidth - glassWidth) / 2;
        float radius = Math.min(19f * scale, glassHeight * 0.34f);
        int tint = (Math.round(opacity * 2.55f) << 24) | tintColor();
        AdninUi.begin(screenWidth, screenHeight, 1, 0, 1);
        try {
            if (opacity < 100) {
                AdninUi.captureTabBackdrop(left, TOP_MARGIN, glassWidth, glassHeight, sceneFramebuffer());
            }
            AdninUi.tabGlass(left, TOP_MARGIN, glassWidth, glassHeight, radius, tint,
                blur, left + glassWidth * 0.31f, TOP_MARGIN);
        } finally {
            AdninUi.end();
        }
    }

    private static int sceneFramebuffer() {
        ContextCapabilities capabilities = GLContext.getCapabilities();
        if (!capabilities.OpenGL30 && !capabilities.GL_ARB_framebuffer_object) return 0;
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft == null) return 0;
        // Lunar can return its cached HUD layer from getFramebuffer() while
        // drawing the Tab. The backing field remains the scene target.
        Framebuffer scene;
        if (MAIN_FRAMEBUFFER == null) {
            scene = minecraft.getFramebuffer();
        } else {
            try { scene = (Framebuffer) MAIN_FRAMEBUFFER.get(minecraft); }
            catch (IllegalAccessException unavailable) { return 0; }
        }
        if (scene == null || scene.framebufferObject <= 0) return 0;
        return scene.framebufferWidth == minecraft.displayWidth && scene.framebufferHeight == minecraft.displayHeight
            ? scene.framebufferObject : 0;
    }

    private static Field mainFramebufferField() {
        for (String name : new String[]{"framebufferMc", "field_147124_at", "aF"}) {
            try {
                Field field = Minecraft.class.getDeclaredField(name);
                if (field.getType() != Framebuffer.class) continue;
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException | RuntimeException unavailable) { }
        }
        return null;
    }

    private static int tintColor() {
        try {
            int tint = Integer.parseInt(AdninGui4.overlayThemeColor, 16) & 0xFFFFFF;
            return tint == LEGACY_DEFAULT_TINT ? NEUTRAL_TINT : tint;
        } catch (NumberFormatException invalid) {
            return NEUTRAL_TINT;
        }
    }

    static float fitScale(float screenWidth, float screenHeight, float width, float height, int percent) {
        float requested = Math.max(65, Math.min(135, percent)) / 100f;
        return Math.min(requested, Math.min((screenWidth - 20) / (width + 2 * SIDE_INSET),
            (screenHeight - 18) / (height + TOP_INSET + BOTTOM_INSET)));
    }

    static void endGlass() {
        if (TRANSFORM.get() == null) return;
        TRANSFORM.remove();
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPopMatrix();
        GL11.glMatrixMode(matrixMode);
        // Glyph draws can reuse the atlas without re-enabling the driver target.
        int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GlStateManager.enableTexture2D();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        if (activeTexture != GL13.GL_TEXTURE0) GlStateManager.setActiveTexture(activeTexture);
    }
}
