import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.font.FontRenderContext;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GLContext;

/** Small, game-independent UI renderer. Fonts are rasterized once from the OS;
 * no external font, resource pack, Forge hook or network resource is required. */
public final class AdninUi {
    public static final int TEXT = 0xFFF8FAFF, MUTED = 0xFFE1E1E6;
    public static final int CARD = 0xFF25282F, BORDER = 0xFF343840;
    public static final int ACCENT = 0xFF7BCAFF, GREEN = 0xFF34C759;
    private static final int ATLAS = 1024, CELL_W = 80, CELL_H = 96, COLUMNS = 12;
    private static final String GLYPHS = " !\"#$%&'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_`abcdefghijklmnopqrstuvwxyz{|}~\u2022\u2026";
    private static final float[] SIZES = {10.0f, 12.0f, 19.0f};
    private static final int[] textures = new int[3];
    private static int configLogoTexture;
    private static boolean configLogoUnavailable;
    private static final float[][] advances = new float[3][GLYPHS.length()];
    private static boolean fontFailed;
    private static final FontRenderContext FONT_CONTEXT = new FontRenderContext(null,true,true);
    private static final String[] FONT_FAMILIES = {"Segoe UI", "Microsoft YaHei UI", "Microsoft JhengHei UI", "Noto Sans CJK SC", "SansSerif", "Dialog"};
    private static final Font[][] fonts = new Font[SIZES.length][FONT_FAMILIES.length];
    private static final java.util.regex.Pattern FORMAT_CODES = java.util.regex.Pattern.compile("(?i)\\u00a7[0-9a-fk-or]");
    private static final java.util.LinkedHashMap<String, UnicodeText> unicode =
        new java.util.LinkedHashMap<String, UnicodeText>(32,0.75f,true);
    private static long unicodeBytes;
    // One bounded native upload buffer, reused for every atlas/Unicode texture.
    // Do not allocate a direct buffer per frame or cache miss: reclamation of
    // those buffers depends on GC even after the OpenGL upload has completed.
    private static final int UPLOAD_BYTES = 256 * 1024;
    private static ByteBuffer uploadPixels;
    private static IntBuffer queryValues;
    private static ByteBuffer colorMaskValues;

    private static final int UNICODE_CACHE_ENTRIES = 256;
    private static final long UNICODE_CACHE_BYTES = 32L * 1024 * 1024;
    private static float opacity = 1, scale = 1, offsetY;
    private static float logicalWidth, logicalHeight;
    private static int viewportX, viewportY, viewportW, viewportH;
    private static int matrixMode, shaderProgram;
    private static int graphicsTextureUnits;
    private static final boolean LUNAR_TRACKS_GL = lunarTracksGlState();
    private static final Backdrop SCENE = new Backdrop(), CONTROL = new Backdrop(), TAB_ALTERNATE = new Backdrop();
    private static final Backdrop BLUR_HORIZONTAL = new Backdrop(), BLUR_VERTICAL = new Backdrop();
    private static final class Backdrop {
        int texture, storageWidth, storageHeight;
        int x, y, width, height;
        boolean valid;
        void release() {
            if (texture != 0) GL11.glDeleteTextures(texture);
            texture = storageWidth = storageHeight = 0;
            valid = false;
        }
    }
    private static float controlScaleX = 1, controlScaleY = 1, controlOffsetX, controlOffsetY;
    private static int glassProgram, glassShape, glassTransform, glassCapture, glassLimit, glassLight, glassTint, glassAlpha, glassBlur, glassPull, glassOptics;
    private static boolean shadeLabels;
    private static int glassTabSources, glassAlternateUv, glassTabOpacity, glassSoftUv, glassSoftMix, glassPanelFilter;
    private static int glassDroplet, glassRimAim, glassContour, glassRecipe;
    private static boolean captureEnabled, glassUnavailable;
    private static int resolveFramebuffer;
    private static int blurProgram, blurPrimaryUv, blurLimit, blurAlternateUv, blurSources, blurSize, blurAxis, blurKernel;
    private static final int BLUR_KERNEL_PAIRS = 10;
    private static final float MAX_TAB_BLUR_RADIUS = 22f;
    private static final float MAX_PANEL_BLUR_RADIUS = 38f;
    private static final float TAB_BLUR_SIGMA = 0.41f;
    private static final int PANEL_GLASS = 0, BUTTON_GLASS = 1, SWITCH_GLASS = 2, SLIDER_GLASS = 3,
        SELECTION_GLASS = 4, ACTION_GLASS = 5, TAB_GLASS = 6;
    private static FloatBuffer blurWeights;
    // The profile's curvature tends to zero at each tangent to a straight side.
    private static final double CORNER_EXPONENT = 2.6;
    private static final int CORNER_SAMPLES = 17, OUTLINE_SAMPLES = 4 * CORNER_SAMPLES;
    private static final String SCENE_SELECTION =
        "uniform sampler2D backdrop, alternateBackdrop;\n" +
        "uniform vec4 capture, alternateUv; uniform vec2 limit; uniform int tabSources;\n" +
        "varying float scene;\n" +
        "bool hasColor(sampler2D image, vec2 endUv) {\n" +
        "  float populated = 0.0;\n" +
        "  for (int j = 0; j < 3; j++) for (int i = 0; i < 4; i++) {\n" +
        "    vec2 uv = endUv * vec2(0.13 + 0.233 * float(i), 0.19 + 0.31 * float(j));\n" +
        "    vec3 rgb = texture2DLod(image, uv, 0.0).rgb;\n" +
        "    populated += step(0.006, max(rgb.r, max(rgb.g, rgb.b)));\n" +
        "  }\n" +
        "  return populated >= 2.0;\n" +
        "}\n" +
        "void selectScene() {\n" +
        "  scene = 1.0;\n" +
        "  if (tabSources == 0 || hasColor(backdrop, limit + capture.zw * 0.5)) return;\n" +
        "  scene = 0.0;\n" +
        "  if (tabSources == 2 && hasColor(alternateBackdrop, alternateUv.zw + alternateUv.xy * 0.5)) scene = 2.0;\n" +
        "}\n";
    private static final String GLASS_VERTEX = "#version 120\n" + SCENE_SELECTION +
        "void main() { gl_Position = ftransform(); selectScene(); }\n";
    private static final String STATIC_GLASS_VERTEX =
        "#version 120\nvarying float scene; void main() { gl_Position = ftransform(); scene = 1.0; }";
    private static final String BLUR_VERTEX = "#version 120\n" + SCENE_SELECTION +
        "void main() { gl_Position = gl_Vertex; selectScene(); }\n";
    private static final String BLUR_FRAGMENT =
        "#version 120\n" +
        "uniform sampler2D backdrop, alternateBackdrop;\n" +
        "uniform vec4 capture, alternateUv; uniform vec2 limit, size, axis, kernel[" + (BLUR_KERNEL_PAIRS + 1) + "];\n" +
        "varying float scene;\n" +
        "vec3 sampleImage(vec2 p) {\n" +
        "  if (scene > 1.5) return texture2D(alternateBackdrop, clamp(p * alternateUv.xy, alternateUv.xy * 0.5, alternateUv.zw)).rgb;\n" +
        "  return texture2D(backdrop, clamp(p * capture.zw, capture.zw * 0.5, limit)).rgb;\n" +
        "}\n" +
        "void main() {\n" +
        "  if (scene < 0.5) { gl_FragColor = vec4(0.0); return; }\n" +
        "  vec2 p = gl_FragCoord.xy * size;\n" +
        "  vec3 rgb;\n" +
        "  if (axis == vec2(0.0)) {\n" +
        "    vec2 d = size * 0.25;\n" +
        "    vec2 diagonal = vec2(d.x, -d.y);\n" +
        "    rgb = (sampleImage(p+d) + sampleImage(p-d) + sampleImage(p+diagonal) + sampleImage(p-diagonal)) * 0.25;\n" +
        "  } else {\n" +
        "    rgb = sampleImage(p) * kernel[0].y;\n" +
        "    for (int i = 1; i <= " + BLUR_KERNEL_PAIRS + "; i++) {\n" +
        "      vec2 d = axis * kernel[i].x;\n" +
        "      rgb += (sampleImage(p+d) + sampleImage(p-d)) * kernel[i].y;\n" +
        "    }\n" +
        "  }\n" +
        "  gl_FragColor = vec4(rgb, 1.0);\n" +
        "}\n";
    // Liquid Glass UI v3.4, MIT copyright 2026 Bilal Abdullah Gürşen.
    // The native port samples a local, single-sample colour capture on LWJGL 2.
    private static final String GLASS_FRAGMENT =
        "#version 120\n" +
        "uniform sampler2D backdrop, alternateBackdrop, softBackdrop;\n" +
        "uniform vec4 shape, transform, capture;\n" +
        "uniform vec2 limit, light, pull; uniform vec4 tint; uniform float alpha, blurRadius;\n" +
        "uniform vec4 optics, droplet, rimAim;\n" +
        "uniform vec2 contour;\n" +
        "uniform float tabOpacity, softMix; uniform bool panelFilter; uniform vec4 alternateUv, softUv; varying float scene;\n" +
        "float extent(vec2 p, float exponent) {\n" +
        "  vec2 v = pow(max(p, 0.0), vec2(exponent));\n" +
        "  return pow(v.x + v.y, 1.0 / exponent);\n" +
        "}\n" +
        "float sdf(vec2 p) {\n" +
        "  vec2 uv = clamp(p / max(shape.xy, vec2(1.0)), -1.4, 1.4);\n" +
        "  p -= pull * (1.0 - uv.yx * uv.yx) * 0.40 + pull.yx * uv.yx * 0.19;\n" +
        "  vec2 q = abs(p) - shape.xy + shape.z;\n" +
        "  float corner = contour.x == 2.0 ? length(max(q, 0.0)) : shape.z * extent(q / shape.z, contour.x);\n" +
        "  float body = corner + min(max(q.x, q.y), 0.0) - shape.z;\n" +
        "  if (droplet.z <= 0.0) return body;\n" +
        "  float drop = length(p - droplet.xy) - droplet.z;\n" +
        "  float neck = max(droplet.w - abs(body - drop), 0.0);\n" +
        "  return min(body, drop) - neck * neck * (0.25 / droplet.w);\n" +
        "}\n" +
        "vec3 readScene(vec2 p) {\n" +
        "  if (scene > 1.5) return texture2D(alternateBackdrop, clamp(p * alternateUv.xy, alternateUv.xy * 0.5, alternateUv.zw)).rgb;\n" +
        "  return texture2D(backdrop, clamp(p * capture.zw, capture.zw * 0.5, limit)).rgb;\n" +
        "}\n" +
        "vec3 sceneBlur(vec2 p, vec2 r) {\n" +
        "  vec3 c = readScene(p);\n" +
        "  if (blurRadius < 0.05) return c;\n" +
        "  vec2 x = vec2(r.x, 0.0), y = vec2(0.0, r.y);\n" +
        "  vec2 a = (x + y) * 0.34, b = (x - y) * 0.34;\n" +
        "  c = c*0.20 + (readScene(p+a)+readScene(p-a)+readScene(p+b)+readScene(p-b))*0.12;\n" +
        "  vec2 u = x*0.91 + y*0.38, v = x*0.38 + y*0.91;\n" +
        "  vec2 s = x*0.91 - y*0.38, t = x*0.38 - y*0.91;\n" +
        "  return c + (readScene(p+u)+readScene(p-u)+readScene(p+v)+readScene(p-v)\n" +
        "             +readScene(p+s)+readScene(p-s)+readScene(p+t)+readScene(p-t))*0.04;\n" +
        "}\n" +
        "vec3 backdropBlur(vec2 p) {\n" +
        "  vec3 soft;\n" +
        "  if (softUv.x > 0.0) {\n" +
        "    soft = texture2D(softBackdrop, clamp(p * softUv.xy, vec2(0.0), softUv.zw)).rgb;\n" +
        "    if (softMix >= 1.0) return soft;\n" +
        "  }\n" +
        "  vec2 r = transform.zw * blurRadius;\n" +
        "  vec3 clear = readScene(p);\n" +
        "  if (blurRadius < 0.05) return clear;\n" +
        "  if (softUv.x == 0.0 && softMix > 0.0) return sceneBlur(p, r);\n" +
        "  vec2 x = vec2(r.x, r.y) * " + (Math.sqrt(2) * TAB_BLUR_SIGMA) + ";\n" +
        "  vec3 nearBlur = clear * 0.25;\n" +
        "  nearBlur += (readScene(p+vec2(x.x,0.0))+readScene(p-vec2(x.x,0.0))\n" +
        "             + readScene(p+vec2(0.0,x.y))+readScene(p-vec2(0.0,x.y))) * 0.125;\n" +
        "  vec2 diagonal = vec2(x.x, -x.y);\n" +
        "  nearBlur += (readScene(p+x)+readScene(p-x)+readScene(p+diagonal)+readScene(p-diagonal)) * 0.0625;\n" +
        "  return softUv.x > 0.0 ? mix(nearBlur, soft, softMix) : nearBlur;\n" +
        "}\n" +
        "// v3.4 glass.frag and control.frag, adapted to GL 2.1 and the host's Y-up local coordinates.\n" +
        "// The surrounding HUD uses straight alpha. Unassociate only at the output boundary.\n" +
        "uniform vec4 recipe; // material, pressed fraction, logical design unit, impact strength\n" +
        "const float SWITCH=2.0, SLIDER=3.0, TABS=4.0, BUTTON=5.0;\n" +
        "vec2 unitDir(vec2 v) { return v*inversesqrt(max(dot(v,v),0.000001)); }\n" +
        "float rise(float distance) {\n" +
        "  float t=pow(clamp(-distance/max(0.001,shape.w),0.0,1.0),1.0/1.4);\n" +
        "  return sqrt(max(0.0,t*(2.0-t)));\n" +
        "}\n" +
        "vec2 slopeAt(vec2 p,float d,float delta) {\n" +
        "  return vec2(sdf(p+vec2(delta,0.0))-d,sdf(p+vec2(0.0,delta))-d);\n" +
        "}\n" +
        "// Clear glass. Outside the bevel there is no decorative colour or gradient.\n" +
        "// At 100% transparency the host omits this pass, including its shadow and blur.\n" +
        "vec4 sheet(vec2 p,float d,float px,float mask) {\n" +
        "  vec2 screen=gl_FragCoord.xy-capture.xy;\n" +
        "  bool tab=tabOpacity>=0.0;\n" +
        "  float amount=tab?tabOpacity:tint.a;\n" +
        "  float depth=clamp(-d/shape.w,0.0,1.0);\n" +
        "  vec2 dir=vec2(0.0);\n" +
        "  if(depth<1.0) dir=unitDir(slopeAt(p,d,0.45));\n" +
        "  float bend=pow(1.0-depth,1.6);\n" +
        "  vec2 delta=dir*optics.x*bend*transform.zw;\n" +
        "  vec3 color;\n" +
        "  if(amount>=1.0 || (tab && scene<0.5)) color=tint.rgb;\n" +
        "  else {\n" +
        "    color=backdropBlur(screen-delta);\n" +
        "    if(bend>0.04) {\n" +
        "      color.r=mix(color.r,readScene(screen-1.042*delta).r,bend*0.24);\n" +
        "      color.b=mix(color.b,readScene(screen-0.958*delta).b,bend*0.24);\n" +
        "    }\n" +
        "    color*=1.0-amount;\n" +
        "  }\n" +
        "  float facing=dot(dir,vec2(-0.64,0.77));\n" +
        "  float glint=0.16+facing*facing*(facing>0.0?0.84:0.45);\n" +
        "  float band=1.0-smoothstep(0.0,1.4*px,abs(d+0.8*px));\n" +
        "  color+=vec3(band*glint*0.39+0.065*bend*glint);\n" +
        "  color*=1.0-0.055*(1.0-smoothstep(0.0,2.0*px,abs(d+2.4*px)));\n" +
        "  return vec4(color,mask*alpha*(tab?min(1.0,amount*5.0):1.0));\n" +
        "}\n" +
        "vec3 lensSample(vec2 p,vec2 dir,float h,float e,float pc,float unit) {\n" +
        "  vec2 offset=vec2(contour.y,0.0)-p*(1.0-1.0/(1.0+optics.y*h));\n" +
        "  vec2 origin=gl_FragCoord.xy-capture.xy+offset*transform.zw;\n" +
        "  vec2 bend=-dir*optics.x*pow(e,1.6)*transform.zw;\n" +
        "  float dispersion=0.12*0.35*(recipe.x==BUTTON?1.0:pc);\n" +
        "  vec2 green=origin+bend;\n" +
        "  float radius=mix(0.35,2.2,pow(e,1.3));\n" +
        "  if(recipe.x!=BUTTON)radius=mix(4.0,radius,pc);\n" +
        "  // The local captures do not have mip chains. Filter in screen space at the equivalent footprint.\n" +
        "  vec2 tap=transform.zw*max(unit*exp2(radius)/2.27,0.0);\n" +
        "  vec2 crossTap=vec2(tap.x,-tap.y);\n" +
        "  vec3 c=readScene(green);\n" +
        "  if(dot(bend,bend)>0.01) {\n" +
        "    c.r=readScene(green+bend*dispersion).r;\n" +
        "    c.b=readScene(green-bend*dispersion).b;\n" +
        "  }\n" +
        "  return c*0.6+0.1*(readScene(green+tap)+readScene(green-tap)+readScene(green+crossTap)+readScene(green-crossTap));\n" +
        "}\n" +
        "vec4 optic(vec2 p,float d,float px,float mask) {\n" +
        "  float pc=recipe.y,unit=recipe.z;\n" +
        "  bool knob=recipe.x==SWITCH || recipe.x==SLIDER;\n" +
        "  bool tabs=recipe.x==TABS;\n" +
        "  float active=knob||tabs?pc:1.0;\n" +
        "  float shadow=0.0;\n" +
        "  if(optics.w>0.0 && mask<1.0) {\n" +
        "    float k=recipe.x==SWITCH?0.65875:1.0;\n" +
        "    float off=unit*22.0*k*(0.5+0.5*pc);\n" +
        "    float softness=unit*34.0*k*(0.6+0.4*pc);\n" +
        "    float shadowNear=1.0-smoothstep(-6.0*unit,softness,sdf(p+vec2(0.0,off)));\n" +
        "    float shadowFar=1.0-smoothstep(-10.0*unit,1.5*softness,sdf(p+vec2(0.0,off*1.6)));\n" +
        "    shadow=(shadowNear+shadowFar)*optics.w*smoothstep(-4.0*unit,14.0*unit,d);\n" +
        "    shadow*=0.08+0.92*smoothstep(-0.1,0.9,-p.y/shape.y);\n" +
        "  }\n" +
        "  if(mask<=0.0)return vec4(0.0,0.0,0.0,alpha*shadow);\n" +
        "  float height=rise(d),depth=1.0-height;\n" +
        "  vec2 slope=slopeAt(p,d,unit*1.25);\n" +
        "  vec2 dir=unitDir(slope);\n" +
        "  vec2 dh=vec2(rise(d+slope.x),rise(d+slope.y))-height;\n" +
        "  float nz=inversesqrt(1.0+dot(dh,dh)*1128.96);\n" +
        "  float e=1.0-smoothstep(0.0,shape.w*0.35,-d);\n" +
        "  vec3 c=tint.rgb;\n" +
        "  float nx=clamp(p.x/shape.x,-1.0,1.0);\n" +
        "  float top=smoothstep(-0.75,0.05,p.y/shape.y)*(1.0-nx*0.12);\n" +
        "  if(!knob || pc>0.001) {\n" +
        "    vec3 sampleRgb=lensSample(p,dir,height,e,pc,unit);\n" +
        "    float filterAmount=tint.a;\n" +
        "    if(recipe.x==BUTTON && tint.a>0.99)filterAmount=1.0-0.2*pow(depth,1.6);\n" +
        "    c=knob?sampleRgb:mix(sampleRgb,tint.rgb,filterAmount);\n" +
        "    if(tabs && pc>0.01) {\n" +
        "      float ink=smoothstep(0.52,0.94,max(sampleRgb.r,max(sampleRgb.g,sampleRgb.b)));\n" +
        "      c=mix(c,mix(sampleRgb,vec3(1.0),0.32),ink*pc);\n" +
        "    }\n" +
        "    c*=pow(max(vec3(0.0),vec3(1.0)-vec3(1.0,1.0,0.72)*(0.18*top*active+0.02)),vec3(1.0/2.2));\n" +
        "  }\n" +
        "  if(knob)c=mix(mix(tint.rgb,tint.rgb*vec3(0.914,0.922,0.937),pow(depth,1.6)),c,pc);\n" +
        "  float up=max(0.0,dir.y),down=max(0.0,-dir.y),left=max(0.0,-dir.x),right=max(0.0,dir.x);\n" +
        "  float q=d/max(shape.w,0.001);\n" +
        "  float a=smoothstep(-0.19,-0.024,q)*(up+0.6*left+0.3*right+0.15*down);\n" +
        "  float b=smoothstep(-0.73,-0.13,q)*left;\n" +
        "  float s=(q+0.45)/0.26;\n" +
        "  float interior=exp(-s*s)*(0.9*right+0.5*up+0.4*left+0.3*down);\n" +
        "  float inner=0.1*active;\n" +
        "  c*=pow(max(0.0,(1.0-2.2*a*inner)*(1.0-2.0*b*inner)*(1.0-1.5*interior*inner)),1.0/2.2);\n" +
        "  float aim=dot(dir,rimAim.xy);\n" +
        "  float facing=max(aim,0.0),away=max(-aim,0.0),lean=rimAim.z;\n" +
        "  vec3 hue=mix(vec3(1.0),mix(vec3(0.82,0.90,1.08),vec3(1.2,0.95,0.78),1.0-smoothstep(-0.5,0.1,nx)),down*0.6);\n" +
        "  hue=mix(hue,vec3(0.12,0.6,1.2),0.85*mix(left,away,lean));\n" +
        "  float rw=max(1.1*px,unit);\n" +
        "  float line=1.0-smoothstep(0.0,1.6*rw,abs(d+1.8*rw));\n" +
        "  float yy=p.y/(30.0*unit);\n" +
        "  float fixedLight=right*right*exp(-yy*yy)*0.9+0.2*down*down+0.55*left*left;\n" +
        "  float rim=mix(fixedLight,0.9*facing*facing+0.55*away*away,lean);\n" +
        "  c+=hue*(line*rim*optics.z+0.02*pow(max(0.0,1.0-nz),6.0)*mix(right,facing,lean));\n" +
        "  c+=vec3(1.0,0.92,0.86)*smoothstep(0.72,0.98,depth)*down*0.08*active;\n" +
        "  float lightRadius=clamp(max(shape.x,shape.y)*1.8,36.0,180.0);\n" +
        "  float spot=max(0.0,1.0-length(p-light)/lightRadius)*recipe.w;\n" +
        "  c=mix(c,vec3(1.0),spot*0.16);\n" +
        "  c+=c*(1.0-clamp(c,0.0,1.0))*spot*0.58;\n" +
        "  float opacity=mask+shadow*(1.0-mask);\n" +
        "  return vec4(clamp(c,0.0,1.0)*mask/max(opacity,0.0001),opacity*alpha);\n" +
        "}\n" +
        "void main() {\n" +
        "  vec2 p=(gl_FragCoord.xy-transform.xy)/transform.zw;\n" +
        "  float d=sdf(p),px=max(0.03,fwidth(d));\n" +
        "  float mask=1.0-smoothstep(-px,px,d);\n" +
        "  if(panelFilter||tabOpacity>=0.0) {\n" +
        "    if(mask<=0.0)discard;\n" +
        "    gl_FragColor=sheet(p,d,px,mask);\n" +
        "  }else{\n" +
        "    if(mask<=0.0 && optics.w<=0.0)discard;\n" +
        "    gl_FragColor=optic(p,d,px,mask);\n" +
        "  }\n" +
        "}\n";
    private static final float[] CORNER_X = new float[OUTLINE_SAMPLES], CORNER_Y = new float[OUTLINE_SAMPLES];
    private static final float[] CIRCLE_X = new float[OUTLINE_SAMPLES], CIRCLE_Y = new float[OUTLINE_SAMPLES];
    static {
        for (int step = 0; step < OUTLINE_SAMPLES; step++) {
            double quarter = step / CORNER_SAMPLES + (step % CORNER_SAMPLES) / (double)(CORNER_SAMPLES - 1);
            double angle = -Math.PI + quarter * Math.PI / 2;
            CORNER_X[step] = continuousAxis(Math.cos(angle));
            CORNER_Y[step] = continuousAxis(Math.sin(angle));
            CIRCLE_X[step] = (float)Math.cos(angle);
            CIRCLE_Y[step] = (float)Math.sin(angle);
        }
    }

    private AdninUi() { }
    public static boolean hasFontFailure() { return fontFailed; }

    private static final class UnicodeText {
        int texture, width, height;
        float advance;
        UnicodeText(int texture,int width,int height,float advance) {
            this.texture=texture;this.width=width;this.height=height;this.advance=advance;
        }
    }

    private static boolean nonAscii(String text) {
        for (int i=0;i<text.length();i++) {
            if (text.charAt(i)=='\u00a7' && i+1<text.length()) { i++;continue; }
            if (GLYPHS.indexOf(text.charAt(i))<0) return true;
        }
        return false;
    }

    private static Font systemFont(int style,String text) {
        for (int i=0;i<FONT_FAMILIES.length;i++) {
            Font candidate=fonts[style][i];
            if (candidate==null) fonts[style][i]=candidate=new Font(FONT_FAMILIES[i],style==0?Font.PLAIN:Font.BOLD,30).deriveFont(SIZES[style]*3);
            if (i==FONT_FAMILIES.length-1 || ((i==0 || !"Dialog".equals(candidate.getFamily())) && candidate.canDisplayUpTo(text)<0))
                return candidate;
        }
        throw new AssertionError("Missing font fallback");
    }

    /** Bounded LRU for translated labels and pasted text. A full localized panel
     * fits without rerasterizing every label each frame; large pasted strings
     * additionally obey a texture-byte budget. */
    private static boolean unicodeText(String text,float x,float y,int argb,int style) {
        String plain=FORMAT_CODES.matcher(text).replaceAll("");
        String key=style+":"+plain;
        UnicodeText item=unicode.get(key);
        if (item==null) {
            BufferedImage bitmap=null;
            try {
                Font font=systemFont(style,plain);
                double measuredWidth=font.getStringBounds(plain,FONT_CONTEXT).getWidth();
                int width=Math.min(4096,Math.max(4,(int)Math.ceil(measuredWidth)+6));
                int height=Math.max(4,(int)Math.ceil(font.getLineMetrics(plain,FONT_CONTEXT).getHeight())+6);
                bitmap=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
                Graphics2D g=bitmap.createGraphics();
                try {
                    g.setFont(font);
                    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
                    g.setColor(java.awt.Color.WHITE);g.drawString(plain,3,g.getFontMetrics().getAscent()+3);
                } finally { g.dispose(); }
                long bytes=(long)width*height*4;
                // Evict before upload, so the temporary new texture cannot exceed
                // the resident GPU budget. Raster dimensions and label layout stay.
                while (!unicode.isEmpty() && (unicode.size()>=UNICODE_CACHE_ENTRIES
                        || unicodeBytes+bytes>UNICODE_CACHE_BYTES)) {
                    String oldest=unicode.keySet().iterator().next();
                    UnicodeText removed=unicode.get(oldest);
                    GL11.glDeleteTextures(removed.texture);
                    unicode.remove(oldest);
                    unicodeBytes -= (long) removed.width * removed.height * 4;
                }
                if (bytes>UNICODE_CACHE_BYTES) return false;
                int texture=uploadTexture(bitmap);
                boolean retained=false;
                try {
                    item=new UnicodeText(texture,width,height,(float)measuredWidth/3);unicode.put(key,item);
                    unicodeBytes += bytes;retained=true;
                } finally { if (!retained) GL11.glDeleteTextures(texture); }
            } catch (Throwable unavailable) {
                fontFailed=true;return false;
            } finally { if (bitmap!=null) bitmap.flush(); }
        }
        GL11.glEnable(GL11.GL_TEXTURE_2D);GL11.glBindTexture(GL11.GL_TEXTURE_2D,item.texture);color(argb,1);
        float left=x-1,top=y-1,right=left+item.width/3f,bottom=top+item.height/3f;
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(0,0);GL11.glVertex2f(left,top);GL11.glTexCoord2f(0,1);GL11.glVertex2f(left,bottom);
        GL11.glTexCoord2f(1,1);GL11.glVertex2f(right,bottom);GL11.glTexCoord2f(1,0);GL11.glVertex2f(right,top);
        GL11.glEnd();return true;
    }

    public static void begin(int width, int height, float uiScale, float y, float alpha) {
        begin((float)width, (float)height, uiScale, y, alpha);
    }

    public static void begin(float width, float height, float uiScale, float y, float alpha) {
        SCENE.valid = CONTROL.valid = TAB_ALTERNATE.valid = false;
        captureEnabled = false;
        IntBuffer viewport = queryBuffer();
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        viewportX = viewport.get(0); viewportY = viewport.get(1);
        viewportW = viewport.get(2); viewportH = viewport.get(3);
        logicalWidth = Math.max(1, width); logicalHeight = Math.max(1, height);
        scale = uiScale; offsetY = y; opacity = Math.max(0, Math.min(1, alpha));
        matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        shaderProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL20.glUseProgram(0);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glScalef(scale, scale, 1);
        GL11.glTranslatef(0, offsetY, 0);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_STENCIL_TEST);
        // Minecraft restores GL_FLAT after several GUI passes. Our coverage
        // fringe needs interpolated alpha; flat shading turns alternating strip
        // triangles into opaque teeth. Own every raster state we depend on.
        GL11.glShadeModel(GL11.GL_SMOOTH);
        GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
        GL11.glDisable(GL11.GL_POLYGON_SMOOTH);
        GL11.glDisable(GL11.GL_POLYGON_STIPPLE);
        GL11.glDisable(GL11.GL_LINE_STIPPLE);
        GL11.glDisable(GL11.GL_COLOR_LOGIC_OP);
        GL11.glDisable(GL11.GL_DITHER);
        GL11.glDisable(GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
        GL11.glDisable(GL13.GL_SAMPLE_COVERAGE);
        GL11.glColorMask(true, true, true, true);
        GL11.glEnable(GL11.GL_BLEND);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        graphicsTextureUnits = Math.min(16, GL11.glGetInteger(GL13.GL_MAX_TEXTURE_UNITS));
        for (int unit = 0; unit < graphicsTextureUnits; unit++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0+unit);
            GL11.glDisable(GL11.GL_TEXTURE_1D);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(org.lwjgl.opengl.GL12.GL_TEXTURE_3D);
            GL11.glDisable(GL13.GL_TEXTURE_CUBE_MAP);
            GL11.glDisable(GL11.GL_TEXTURE_GEN_S);
            GL11.glDisable(GL11.GL_TEXTURE_GEN_T);
            GL11.glDisable(GL11.GL_TEXTURE_GEN_R);
            GL11.glDisable(GL11.GL_TEXTURE_GEN_Q);
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GL11.glMatrixMode(GL11.GL_TEXTURE);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
    }

    public static void shadeLabels(boolean enabled) { shadeLabels=enabled; }

    public static void end() {
        shadeLabels=false;
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glMatrixMode(GL11.GL_TEXTURE);
        GL11.glPopMatrix();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPopMatrix();
        GL11.glPopAttrib();
        if (LUNAR_TRACKS_GL) restoreLunarState();
        GL20.glUseProgram(shaderProgram);
        GL11.glMatrixMode(matrixMode);
        opacity = 1;
    }

    private static boolean lunarTracksGlState() {
        try {
            GL11.class.getDeclaredMethod("lunar$setCapability", int.class, boolean.class);
            return true;
        } catch (NoSuchMethodException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private static void restoreLunarState() {
        // Lunar observes these LWJGL setters when it prepares buffered HUD draws.
        // Its tracker never sees the driver restore the saved attribute stack.
        int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        for (int unit = 0; unit < graphicsTextureUnits; unit++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            publishCapability(GL11.GL_TEXTURE_2D);
        }
        GL13.glActiveTexture(activeTexture);
        publishCapability(GL11.GL_ALPHA_TEST);
        publishCapability(GL11.GL_BLEND);
        publishCapability(GL11.GL_CULL_FACE);
        publishCapability(GL11.GL_DEPTH_TEST);
        publishCapability(GL11.GL_LIGHTING);
        GL14.glBlendFuncSeparate(GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),
            GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        GL11.glShadeModel(GL11.glGetInteger(GL11.GL_SHADE_MODEL));
        if (colorMaskValues == null) colorMaskValues = BufferUtils.createByteBuffer(16);
        colorMaskValues.clear();
        GL11.glGetBoolean(GL11.GL_COLOR_WRITEMASK, colorMaskValues);
        GL11.glColorMask(colorMaskValues.get(0) != 0, colorMaskValues.get(1) != 0,
            colorMaskValues.get(2) != 0, colorMaskValues.get(3) != 0);
    }

    private static void publishCapability(int capability) {
        if (GL11.glIsEnabled(capability)) GL11.glEnable(capability);
        else GL11.glDisable(capability);
    }

    public static float opacity(float value) {
        float old = opacity; opacity = value; return old;
    }

    private static boolean prepareGlass() {
        if (glassUnavailable) return false;
        if (glassProgram != 0) return true;
        if (GL11.glGetInteger(GL20.GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS) >= 2) {
            glassProgram = linkProgram(GLASS_VERTEX, GLASS_FRAGMENT);
        }
        if (glassProgram == 0) glassProgram = linkProgram(STATIC_GLASS_VERTEX, GLASS_FRAGMENT);
        if (glassProgram == 0) {
            glassUnavailable = true;
            return false;
        }
        int program = glassProgram;
        glassShape = GL20.glGetUniformLocation(program, "shape");
        glassTransform = GL20.glGetUniformLocation(program, "transform");
        glassCapture = GL20.glGetUniformLocation(program, "capture");
        glassLimit = GL20.glGetUniformLocation(program, "limit");
        glassLight = GL20.glGetUniformLocation(program, "light");
        glassTint = GL20.glGetUniformLocation(program, "tint");
        glassAlpha = GL20.glGetUniformLocation(program, "alpha");
        glassBlur = GL20.glGetUniformLocation(program, "blurRadius");
        glassPull = GL20.glGetUniformLocation(program, "pull");
        glassOptics = GL20.glGetUniformLocation(program, "optics");
        glassTabSources = GL20.glGetUniformLocation(program, "tabSources");
        glassAlternateUv = GL20.glGetUniformLocation(program, "alternateUv");
        glassTabOpacity = GL20.glGetUniformLocation(program, "tabOpacity");
        glassSoftUv = GL20.glGetUniformLocation(program, "softUv");
        glassSoftMix = GL20.glGetUniformLocation(program, "softMix");
        glassPanelFilter = GL20.glGetUniformLocation(program, "panelFilter");
        glassDroplet = GL20.glGetUniformLocation(program, "droplet");
        glassRimAim = GL20.glGetUniformLocation(program, "rimAim");
        glassRecipe = GL20.glGetUniformLocation(program, "recipe");
        glassContour = GL20.glGetUniformLocation(program, "contour");
        GL20.glUseProgram(program);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "softBackdrop"), 2);
        GL20.glUseProgram(0);
        return true;
    }

    private static int linkProgram(String vertexSource, String fragmentSource) {
        int vertex = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        int fragment = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            if (vertex == 0 || fragment == 0) return 0;
            GL20.glShaderSource(vertex, vertexSource);
            GL20.glCompileShader(vertex);
            GL20.glShaderSource(fragment, fragmentSource);
            GL20.glCompileShader(fragment);
            if (GL20.glGetShaderi(vertex, GL20.GL_COMPILE_STATUS) == 0 ||
                    GL20.glGetShaderi(fragment, GL20.GL_COMPILE_STATUS) == 0) return 0;
            int program = GL20.glCreateProgram();
            if (program == 0) return 0;
            GL20.glAttachShader(program, vertex);
            GL20.glAttachShader(program, fragment);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
                GL20.glDeleteProgram(program);
                return 0;
            }
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "backdrop"), 0);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "alternateBackdrop"), 1);
            GL20.glUseProgram(0);
            return program;
        } finally {
            if (vertex != 0) GL20.glDeleteShader(vertex);
            if (fragment != 0) GL20.glDeleteShader(fragment);
        }
    }

    /** Capture this frame before painting glass over it. */
    public static void captureBackdrop(float x, float y, float width, float height) {
        captureBackdrop(x, y, width, height, 0);
    }

    static void captureBackdrop(float x, float y, float width, float height, int worldFramebuffer) {
        captureEnabled = opacity > 0 && viewportW > 0 && viewportH > 0 && prepareGlass();
        capture(SCENE, x, y, width, height, 52, worldFramebuffer);
    }

    static void captureTabBackdrop(float x, float y, float width, float height, int worldFramebuffer) {
        ContextCapabilities capabilities = GLContext.getCapabilities();
        boolean canResolve = capabilities.OpenGL30 || capabilities.GL_ARB_framebuffer_object;
        int draw = canResolve ? GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) : 0;
        boolean separateWorld = canResolve && worldFramebuffer > 0 && worldFramebuffer != draw
            && GL30.glIsFramebuffer(worldFramebuffer);
        // Prefer the window's finished image, but inside an offscreen HUD
        // prefer the world that will be composited underneath it.
        captureEnabled = opacity > 0 && viewportW > 0 && viewportH > 0 && prepareGlass() && glassTabSources >= 0;
        capture(SCENE, x, y, width, height, 40, draw != 0 && separateWorld ? worldFramebuffer : 0);
        if (separateWorld) capture(TAB_ALTERNATE, x, y, width, height, 40, draw == 0 ? worldFramebuffer : 0);
    }

    private static void capture(Backdrop target, float x, float y, float width, float height, float padding,
            int worldFramebuffer) {
        target.valid = false;
        if (!captureEnabled) return;
        float sx = viewportW * scale / logicalWidth, sy = viewportH * scale / logicalHeight;
        int margin = (int)Math.ceil(padding * Math.max(sx, sy)) + 2;
        int left = Math.max(viewportX, viewportX + (int)Math.floor(x*sx) - margin);
        int right = Math.min(viewportX+viewportW, viewportX + (int)Math.ceil((x+width)*sx) + margin);
        int bottom = Math.max(viewportY, viewportY+viewportH - (int)Math.ceil((y+offsetY+height)*sy) - margin);
        int top = Math.min(viewportY+viewportH, viewportY+viewportH - (int)Math.floor((y+offsetY)*sy) + margin);
        int w = right-left, h = top-bottom;
        if (w <= 0 || h <= 0) return;
        if (target.texture == 0) {
            int max = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
            if (viewportW > max || viewportH > max) return;
            target.texture = GL11.glGenTextures();
            if (target.texture == 0) return;
        }
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.texture);
        try {
            // Keep a little room for controls that swell over several consecutive frames.
            int storageW = target == CONTROL ? Math.min(viewportW, (w + 31) / 32 * 32) : w;
            int storageH = target == CONTROL ? Math.min(viewportH, (h + 31) / 32 * 32) : h;
            if (!allocateBoundBackdrop(target, storageW, storageH)) return;
            if (!copyBackdrop(target, left, bottom, w, h, worldFramebuffer)) return;
            target.x = left; target.y = bottom; target.width = w; target.height = h;
            target.valid = true;
        } finally { GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous); }
    }

    private static boolean allocateBoundBackdrop(Backdrop target, int w, int h) {
        if (w <= target.storageWidth && h <= target.storageHeight) return true;
        int storageWidth = Math.max(w, target.storageWidth);
        int storageHeight = Math.max(h, target.storageHeight);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        ContextCapabilities capabilities = GLContext.getCapabilities();
        int unpack = capabilities.OpenGL21 || capabilities.GL_ARB_pixel_buffer_object
            ? GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING) : 0;
        if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        try {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, storageWidth, storageHeight, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
            if (GL11.glGetError() != GL11.GL_NO_ERROR) return false;
            target.storageWidth = storageWidth;
            target.storageHeight = storageHeight;
            return true;
        } finally {
            if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
        }
    }

    private static boolean copyBackdrop(Backdrop target, int x, int y, int width, int height, int worldFramebuffer) {
        ContextCapabilities capabilities = GLContext.getCapabilities();
        boolean canResolve = capabilities.OpenGL30 || capabilities.GL_ARB_framebuffer_object;
        int samples = GL11.glGetInteger(GL13.GL_SAMPLE_BUFFERS);
        int draw = canResolve ? GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) : 0;
        int read = canResolve ? GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) : draw;
        int source = worldFramebuffer > 0 && canResolve && GL30.glIsFramebuffer(worldFramebuffer)
            ? worldFramebuffer : draw;
        int colorBuffer = source == draw ? GL11.glGetInteger(GL11.GL_DRAW_BUFFER) : GL30.GL_COLOR_ATTACHMENT0;
        if (colorBuffer == GL11.GL_NONE) return false;
        if (samples == 0 && source == draw && draw == read && colorBuffer == GL11.glGetInteger(GL11.GL_READ_BUFFER)) {
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, x, y, width, height);
            return GL11.glGetError() == GL11.GL_NO_ERROR;
        }
        if (!canResolve) return false;
        if (resolveFramebuffer == 0) resolveFramebuffer = GL30.glGenFramebuffers();
        if (resolveFramebuffer == 0) return false;
        // The world target may be separate from the HUD. Copy its color without
        // changing the framebuffer into which the client is drawing the Tab.
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source);
        int previousReadBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            GL11.glReadBuffer(colorBuffer);
            if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                return false;
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, resolveFramebuffer);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, target.texture, 0);
            try {
                if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                    return false;
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL30.glBlitFramebuffer(x, y, x + width, y + height, 0, 0, width, height,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                return GL11.glGetError() == GL11.GL_NO_ERROR;
            } finally {
                GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, 0, 0);
            }
        } finally {
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glReadBuffer(previousReadBuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }

    /** Prefilter then blur on a smaller grid before the full-resolution optical pass. */
    private static Backdrop softenBackdrop(Backdrop source, Backdrop alternate, float sigmaX, float sigmaY, int grid,
            boolean validateScene) {
        ContextCapabilities capabilities = GLContext.getCapabilities();
        if ((!capabilities.OpenGL30 && !capabilities.GL_ARB_framebuffer_object) || glassTabSources < 0) return null;
        if (blurProgram == 0) {
            blurProgram = linkProgram(BLUR_VERTEX, BLUR_FRAGMENT);
            if (blurProgram == 0) blurProgram = -1;
            else {
                blurPrimaryUv = GL20.glGetUniformLocation(blurProgram, "capture");
                blurLimit = GL20.glGetUniformLocation(blurProgram, "limit");
                blurAlternateUv = GL20.glGetUniformLocation(blurProgram, "alternateUv");
                blurSources = GL20.glGetUniformLocation(blurProgram, "tabSources");
                blurSize = GL20.glGetUniformLocation(blurProgram, "size");
                blurAxis = GL20.glGetUniformLocation(blurProgram, "axis");
                blurKernel = GL20.glGetUniformLocation(blurProgram, "kernel[0]");
            }
        }
        if (blurProgram < 0) return null;
        if (resolveFramebuffer == 0) resolveFramebuffer = GL30.glGenFramebuffers();
        if (resolveFramebuffer == 0) return null;
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, resolveFramebuffer);
            GL11.glDisable(GL11.GL_BLEND);
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL20.glUseProgram(blurProgram);
            Backdrop input = source, output = BLUR_VERTICAL;
            int width = source.width, height = source.height;
            for (int reduction = 2; ; reduction *= 2) {
                width = (width + 1) / 2;
                height = (height + 1) / 2;
                boolean first = input == source;
                if (!blurPass(input, first ? alternate : null, output, width, height, 0, 0, 0, first && validateScene)) return null;
                input = output;
                output = output == BLUR_VERTICAL ? BLUR_HORIZONTAL : BLUR_VERTICAL;
                if (reduction == grid) break;
            }
            float sigmaU = gridSigma(sigmaX * width / source.width);
            float sigmaV = gridSigma(sigmaY * height / source.height);
            if (!blurPass(input, null, output, width, height, 1, 0, sigmaU, false)
                    || !blurPass(output, null, input, width, height, 0, 1, sigmaV, false)) return null;
            return input;
        } finally {
            GL20.glUseProgram(0);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GL11.glViewport(viewportX, viewportY, viewportW, viewportH);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, source.texture);
        }
    }

    private static float gridSigma(float target) {
        // Account for the average variance added by downsampling and bilinear reconstruction.
        return (float)Math.sqrt(Math.max(0.09f, target * target - 0.25f));
    }

    private static boolean blurPass(Backdrop source, Backdrop alternate, Backdrop target, int width, int height,
            float axisX, float axisY, float sigma, boolean validate) {
        if (target.texture == 0) target.texture = GL11.glGenTextures();
        if (target.texture == 0) return false;
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.texture);
        if (!allocateBoundBackdrop(target, width, height)) return false;
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
            GL11.GL_TEXTURE_2D, target.texture, 0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return false;
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, source.texture);
        GL20.glUniform4f(blurPrimaryUv, 0, 0, 1f / source.storageWidth, 1f / source.storageHeight);
        GL20.glUniform2f(blurLimit, (source.width - 0.5f) / source.storageWidth, (source.height - 0.5f) / source.storageHeight);
        if (alternate != null) GL20.glUniform4f(blurAlternateUv, 1f / alternate.storageWidth,
            1f / alternate.storageHeight, (alternate.width - 0.5f) / alternate.storageWidth,
            (alternate.height - 0.5f) / alternate.storageHeight);
        GL20.glUniform1i(blurSources, alternate != null ? 2 : validate ? 1 : 0);
        GL20.glUniform2f(blurSize, (float)source.width / width, (float)source.height / height);
        GL20.glUniform2f(blurAxis, axisX, axisY);
        if (sigma > 0) uploadBlurKernel(sigma);
        GL11.glViewport(0, 0, width, height);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(-1, -1); GL11.glVertex2f(1, -1);
        GL11.glVertex2f(1, 1); GL11.glVertex2f(-1, 1);
        GL11.glEnd();
        target.width = width; target.height = height;
        return GL11.glGetError() == GL11.GL_NO_ERROR;
    }

    private static void uploadBlurKernel(float sigma) {
        int weights = (BLUR_KERNEL_PAIRS + 1) * 2;
        if (blurWeights == null) blurWeights = BufferUtils.createFloatBuffer(weights);
        float radius = Math.min(9f, sigma);
        double exponent = -0.5 / (radius * radius);
        float total = 1;
        blurWeights.put(0, 0).put(1, 1);
        // Bilinear sampling combines each pair of adjacent Gaussian taps.
        for (int pair = 1; pair <= BLUR_KERNEL_PAIRS; pair++) {
            int a = 2 * pair - 1, b = a + 1;
            float wa = (float)Math.exp(exponent * a * a), wb = (float)Math.exp(exponent * b * b);
            float weight = wa + wb;
            blurWeights.put(2 * pair, weight > 0 ? a + wb / weight : a).put(2 * pair + 1, weight);
            total += 2 * weight;
        }
        for (int i = 1; i < weights; i += 2) blurWeights.put(i, blurWeights.get(i) / total);
        GL20.glUniform2(blurKernel, blurWeights);
    }

    public static void panelGlass(float x, float y, float w, float h, float radius, int tint,
            float blurPercent, float mouseX, float mouseY) {
        float blurRadius = Math.max(0, Math.min(100, blurPercent)) * MAX_PANEL_BLUR_RADIUS / 100f;
        glass(SCENE, x, y, w, h, radius, tint, blurRadius, mouseX, mouseY, 0, 0, PANEL_GLASS, -1, null);
    }

    static void tabGlass(float x, float y, float w, float h, float radius, int tint, int blur,
            float mouseX, float mouseY) {
        float materialOpacity = (tint >>> 24) / 255f;
        if (materialOpacity <= 0) return;
        Backdrop source = SCENE.valid ? SCENE : TAB_ALTERNATE;
        Backdrop alternate = source == SCENE && TAB_ALTERNATE.valid ? TAB_ALTERNATE : null;
        radius = Math.min(radius, Math.min(w, h) / 2);
        tabShadow(x, y, w, h, radius, materialOpacity);
        float blurRadius = blur * MAX_TAB_BLUR_RADIUS / 100;
        int material = (tint & 0xFFFFFF) | Math.round(110 * materialOpacity) << 24;
        glass(source, x, y, w, h, radius, material, blurRadius, mouseX, mouseY, 0, 0, TAB_GLASS,
            materialOpacity, alternate);
    }

    private static void tabShadow(float x, float y, float w, float h, float radius, float alpha) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        // Start with a narrow contact shadow, then let the ambient shadow dissipate.
        for (int band = 0; band < 4; band++) {
            float start = band / 4f, end = (band + 1) / 4f;
            GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
            for (int i = 0; i <= OUTLINE_SAMPLES; i++) {
                color(0x46000000, alpha * (1 - start) * (1 - start) * (1 - start));
                shadowEdge(x, y, w, h, radius, i, start);
                color(0x46000000, alpha * (1 - end) * (1 - end) * (1 - end));
                shadowEdge(x, y, w, h, radius, i, end);
            }
            GL11.glEnd();
        }
    }

    private static void shadowEdge(float x, float y, float w, float h, float radius, int step, float t) {
        float spread = 10 * t;
        edge(x - spread, y - spread + 3 * t, w + 2 * spread, h + 2 * spread,
            radius + spread, radius + spread, step, 0, false);
    }

    public static void glass(float x, float y, float w, float h, float radius, int tint, float blurRadius, float mouseX, float mouseY) {
        glass(x, y, w, h, radius, tint, blurRadius, mouseX, mouseY, 0, 0);
    }

    public static void glass(float x, float y, float w, float h, float radius, int tint, float blurRadius,
            float mouseX, float mouseY, float pullX, float pullY) {
        glass(SCENE, x, y, w, h, radius, tint, blurRadius, mouseX, mouseY, pullX, pullY, BUTTON_GLASS, -1, null);
    }

    public static void controlGlass(float x, float y, float w, float h, int tint, float mouseX, float mouseY, float pullX, float pullY) {
        controlGlass(x, y, w, h, tint, mouseX, mouseY, 0.75f, pullX, pullY, BUTTON_GLASS);
    }

    public static void selectionGlass(float x, float y, float w, float h, int tint, float mouseX, float mouseY) {
        float clear=1-(tint>>>24)/255f;
        controlGlass(x, y, w, h, Math.min(w,h)/2, tint, mouseX, mouseY, (4-3.65f*clear)*h/80f, 0, SELECTION_GLASS);
    }

    /** The clear switch lens refracts the track painted immediately below it. */
    public static void switchGlass(float x, float y, float w, float h, float radius, int tint, float mouseX, float mouseY) {
        controlGlass(x, y, w, h, radius, tint, mouseX, mouseY, h * 0.065f, 0, SWITCH_GLASS);
    }

    public static void sliderGlass(float x, float y, float w, float h, float radius, int tint, float mouseX, float mouseY,
            float sampleShift) {
        controlGlass(x, y, w, h, radius, tint, mouseX, mouseY, h * 0.065f, sampleShift, SLIDER_GLASS);
    }

    static void droplet(float x,float y,float w,float h,float radius,int tint,float mouseX,float mouseY,
            float dropX,float dropY,float dropRadius,float bridge,float hover,float press,float impactX,float impactY) {
        float left=Math.min(x,dropX-dropRadius),right=Math.max(x+w,dropX+dropRadius);
        captureControl(left,y,right-left,h);
        glass(CONTROL,x,y,w,h,radius,tint,0.35f,impactX,impactY,0,0,ACTION_GLASS,-1,null,
            dropX,dropY,dropRadius,Math.max(0.001f,bridge),mouseX-x-w/2,y+h/2-mouseY,hover*0.4f,0,press,h/120f);
    }

    static void trackLens(float x,float y,float width,float height,float unit,int ink,float pc,
            boolean toggle,float mouseX,float mouseY,float sampleShift) {
        // A fully frosted thumb never reads the track. Reuse the scene binding on idle frames.
        Backdrop texture=SCENE;
        if(pc>0.001f || !texture.valid) {
            captureControl(x,y,width,height);
            texture=CONTROL;
        }
        int type=toggle?SWITCH_GLASS:SLIDER_GLASS;
        glass(texture,x,y,width,height,height/2-unit,ink,0.35f,mouseX,mouseY,0,0,type,-1,null,
            0,0,0,0,mouseX-x-width/2,y+height/2-mouseY,0.4f,sampleShift,pc,unit);
    }

    static void tabLens(float x,float y,float w,float h,float strength,float mouseX,float mouseY,boolean enabled){
        captureControl(x,y,w,h);
        int tint=Math.round((enabled?54:24)*(1-strength))<<24|0xFFFFFF;
        glass(CONTROL,x,y,w,h,Math.min(w,h)/2-0.25f,tint,0.35f,mouseX,mouseY,0,0,SELECTION_GLASS,-1,null,
            0,0,0,0,mouseX-x-w/2,y+h/2-mouseY,0.4f,0,strength,h/((1+0.35f*strength)*80));
    }

    /** Draw the body and moving droplet with a single interpolated glass boundary. */
    public static void actionGlass(float x, float y, float w, float h, float radius, int tint, float mouseX, float mouseY,
            float pullX, float pullY, float dropX, float dropY, float dropRadius, float bridge,
            float aimX, float aimY, float rimMix) {
        float left = Math.min(x, dropX - dropRadius), top = Math.min(y, dropY - dropRadius);
        float right = Math.max(x + w, dropX + dropRadius), bottom = Math.max(y + h, dropY + dropRadius);
        captureControl(left, top, right - left, bottom - top);
        float distance = (float)Math.hypot(aimX, aimY);
        if (distance > 0.5f) {
            aimX /= distance;
            aimY /= distance;
        } else {
            aimX = 0;
            aimY = 1;
        }
        glass(CONTROL, x, y, w, h, radius, tint, 0.75f, mouseX, mouseY, pullX, pullY,
            ACTION_GLASS, -1, null, dropX, dropY, dropRadius, Math.max(0.001f, bridge), aimX, aimY, rimMix, 0);
    }

    private static void controlGlass(float x, float y, float w, float h, int tint, float mouseX, float mouseY,
            float blurRadius, float pullX, float pullY, int material) {
        // Include the already painted track or navigation behind the control.
        captureControl(x, y, w, h);
        glass(CONTROL, x, y, w, h, Math.min(w, h) / 2, tint, blurRadius, mouseX, mouseY, pullX, pullY,
            material, -1, null);
    }

    private static void controlGlass(float x, float y, float w, float h, float radius, int tint,
            float mouseX, float mouseY, float blurRadius, float sampleShift, int material) {
        captureControl(x, y, w, h);
        glass(CONTROL, x, y, w, h, radius, tint, blurRadius, mouseX, mouseY, 0, 0,
            material, -1, null, 0, 0, 0, 0, 0, 0, 0, sampleShift);
    }

    private static void captureControl(float x, float y, float w, float h) {
        capture(CONTROL, x * controlScaleX + controlOffsetX, y * controlScaleY + controlOffsetY,
            w * controlScaleX, h * controlScaleY, 17, 0);
    }

    private static void glass(Backdrop backdrop, float x, float y, float w, float h, float radius, int tint, float blurRadius,
            float mouseX, float mouseY, float pullX, float pullY, int material, float tabOpacity, Backdrop alternate) {
        glass(backdrop, x, y, w, h, radius, tint, blurRadius, mouseX, mouseY, pullX, pullY, material, tabOpacity,
            alternate, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    private static void glass(Backdrop backdrop, float x, float y, float w, float h, float radius, int tint, float blurRadius,
            float mouseX, float mouseY, float pullX, float pullY, int material, float tabOpacity, Backdrop alternate,
            float dropX, float dropY, float dropRadius, float softness, float aimX, float aimY, float rimMix, float sampleShift) {
        float pc=material>=SWITCH_GLASS && material<=SELECTION_GLASS?1-(tint>>>24)/255f:0;
        float unit=h/(material==SWITCH_GLASS?51:material==SLIDER_GLASS?68:material==SELECTION_GLASS?80:120);
        glass(backdrop,x,y,w,h,radius,tint,blurRadius,mouseX,mouseY,pullX,pullY,material,tabOpacity,alternate,
            dropX,dropY,dropRadius,softness,aimX,aimY,rimMix,sampleShift,pc,unit);
    }

    private static void glass(Backdrop backdrop, float x, float y, float w, float h, float radius, int tint, float blurRadius,
            float mouseX, float mouseY, float pullX, float pullY, int material, float tabOpacity, Backdrop alternate,
            float dropX, float dropY, float dropRadius, float softness, float aimX, float aimY, float rimMix, float sampleShift,
            float press, float unit) {
        boolean panelFilter = material == PANEL_GLASS;
        boolean tab = material == TAB_GLASS;
        boolean capsule = material >= SWITCH_GLASS && material <= ACTION_GLASS;
        if (!backdrop.valid) {
            int fallback = tabOpacity < 0 ? tint : (tint & 0xFFFFFF) | Math.round(255 * tabOpacity) << 24;
            if (capsule) capsule(x, y, w, h, radius, fallback);
            else round(x, y, w, h, radius, fallback);
            if (dropRadius > 0) circle(dropX - dropRadius, dropY - dropRadius, dropRadius * 2, fallback);
            return;
        }
        float sx = viewportW * scale / logicalWidth, sy = viewportH * scale / logicalHeight;
        float radiusClamped = Math.min(radius, Math.min(w, h)/2);
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        ContextCapabilities capabilities = GLContext.getCapabilities();
        boolean samplerObjects = capabilities.OpenGL33 || capabilities.GL_ARB_sampler_objects;
        int sampler = samplerObjects ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;
        int alternateBinding = 0, alternateSampler = 0;
        if (alternate != null) {
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            alternateBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            alternateSampler = samplerObjects ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;
            if (alternateSampler != 0) GL33.glBindSampler(1, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, alternate.texture);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
        }
        if (sampler != 0) GL33.glBindSampler(0, 0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, backdrop.texture);
        float filterMix = 0;
        Backdrop soft = null;
        if (blurRadius > 0 && (tab || panelFilter && (tint >>> 24) < 255)) {
            // Keep the reduced resolution fixed throughout a gesture. A wider Config
            // panel uses a smaller sampling grid to keep the Gaussian passes cheap.
            int grid = panelFilter ? 4 : 2;
            float maxRadius = panelFilter ? MAX_PANEL_BLUR_RADIUS : MAX_TAB_BLUR_RADIUS;
            float maxSigma = maxRadius * TAB_BLUR_SIGMA * Math.max(sx, sy);
            while (maxSigma > 8 * grid && grid < 16) grid *= 2;
            float sigmaX = blurRadius * TAB_BLUR_SIGMA * sx, sigmaY = blurRadius * TAB_BLUR_SIGMA * sy;
            filterMix = Math.max(0, Math.min(1, (Math.min(sigmaX, sigmaY) / grid - 0.45f) / 0.45f));
            if (filterMix > 0) soft = softenBackdrop(backdrop, alternate, sigmaX, sigmaY, grid, tabOpacity >= 0);
        }
        int softBinding = 0, softSampler = 0;
        if (soft != null) {
            GL13.glActiveTexture(GL13.GL_TEXTURE2);
            softBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            softSampler = samplerObjects ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;
            if (softSampler != 0) GL33.glBindSampler(2, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, soft.texture);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
        }
        GL20.glUseProgram(glassProgram);
        try {
            float pc=Math.max(0,Math.min(1,press));
            float bevel=unit*(50.4f+11.6f*pc),bend=unit*(44-7*pc),zoom=0,shine=0.55f;
            float shadow=0.12f*(0.55f+0.45f*pc);
            boolean knob=material==SWITCH_GLASS || material==SLIDER_GLASS;
            if(panelFilter||tab){
                bevel=Math.min(tab?7:12,radiusClamped);
                bend=tab?13:10;
                shadow=0;
            }else if(knob){
                boolean toggle=material==SWITCH_GLASS;
                float k=toggle?51*1.55f/120:1;
                bevel=unit*((toggle?51:68)*0.42f*(1-pc)+62*k*pc);
                bend=unit*(6*k*(1-pc)+(toggle?26:37)*pc)*(0.06f+0.94f*pc);
                shine*=0.04f+0.96f*pc;
                shadow*=pc;
            }else if(material==SELECTION_GLASS){
                bevel=Math.min(radiusClamped,h*0.52f);
                bend=unit*33.3f*pc;
                zoom=0.12f*pc;
                shadow*=pc;
            }
            if(aimX==0 && aimY==0) { aimX=mouseX-x-w/2; aimY=y+h/2-mouseY; }
            double angle=Math.rint(Math.atan2(aimY,aimX)*360/Math.PI)*Math.PI/360;
            aimX=(float)Math.cos(angle);aimY=(float)Math.sin(angle);
            GL20.glUniform4f(glassRecipe,material,pc,Math.max(0.001f,unit),material==SELECTION_GLASS?0:pc);
            GL20.glUniform4f(glassShape, w/2, h/2, Math.max(0.1f, radiusClamped), bevel);
            float cx = (x + w / 2) * controlScaleX + controlOffsetX;
            float cy = (y + h / 2) * controlScaleY + controlOffsetY;
            GL20.glUniform4f(glassTransform, viewportX+cx*sx, viewportY+viewportH-(cy+offsetY)*sy,
                sx*controlScaleX, sy*controlScaleY);
            GL20.glUniform4f(glassCapture, backdrop.x, backdrop.y, 1f/backdrop.storageWidth, 1f/backdrop.storageHeight);
            GL20.glUniform2f(glassLimit, (backdrop.width-0.5f)/backdrop.storageWidth, (backdrop.height-0.5f)/backdrop.storageHeight);
            GL20.glUniform2f(glassLight, (mouseX-cx)/controlScaleX, (cy-mouseY)/controlScaleY);
            GL20.glUniform4f(glassTint, ((tint>>>16)&255)/255f, ((tint>>>8)&255)/255f, (tint&255)/255f,
                (tint>>>24)/255f);
            GL20.glUniform1f(glassAlpha, opacity);
            GL20.glUniform1f(glassBlur, blurRadius);
            GL20.glUniform1i(glassTabSources, alternate != null ? 2 : tabOpacity >= 0 ? 1 : 0);
            GL20.glUniform1f(glassTabOpacity, tabOpacity);
            GL20.glUniform1i(glassPanelFilter, panelFilter ? 1 : 0);
            GL20.glUniform1f(glassSoftMix, filterMix * filterMix * (3 - 2 * filterMix));
            if (soft == null) GL20.glUniform4f(glassSoftUv, 0, 0, 0, 0);
            else GL20.glUniform4f(glassSoftUv,
                (float)soft.width / backdrop.width / soft.storageWidth,
                (float)soft.height / backdrop.height / soft.storageHeight,
                (soft.width - 0.5f) / soft.storageWidth, (soft.height - 0.5f) / soft.storageHeight);
            if (alternate != null) GL20.glUniform4f(glassAlternateUv,
                1f/alternate.storageWidth, 1f/alternate.storageHeight,
                (alternate.width-0.5f)/alternate.storageWidth, (alternate.height-0.5f)/alternate.storageHeight);
            GL20.glUniform2f(glassPull, pullX, -pullY);
            GL20.glUniform4f(glassOptics, bend, zoom, shine, shadow);
            GL20.glUniform4f(glassDroplet, dropX - x - w / 2, y + h / 2 - dropY, dropRadius, softness);
            GL20.glUniform4f(glassRimAim, aimX, aimY, rimMix, material == ACTION_GLASS ? 1 : 0);
            GL20.glUniform2f(glassContour, capsule ? 2f : (float)CORNER_EXPONENT, sampleShift);
            float pad = (shadow > 0 ? Math.max(6,unit*90) : 2) + Math.max(Math.abs(pullX), Math.abs(pullY)) + softness / 4;
            float left = dropRadius > 0 ? Math.min(x, dropX - dropRadius) : x;
            float top = dropRadius > 0 ? Math.min(y, dropY - dropRadius) : y;
            float right = dropRadius > 0 ? Math.max(x + w, dropX + dropRadius) : x + w;
            float bottom = dropRadius > 0 ? Math.max(y + h, dropY + dropRadius) : y + h;
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(left-pad, top-pad); GL11.glVertex2f(left-pad, bottom+pad);
            GL11.glVertex2f(right+pad, bottom+pad); GL11.glVertex2f(right+pad, top-pad);
            GL11.glEnd();
        } finally {
            GL20.glUseProgram(0);
            if (soft != null) {
                GL13.glActiveTexture(GL13.GL_TEXTURE2);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, softBinding);
                if (softSampler != 0) GL33.glBindSampler(2, softSampler);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
            }
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
            if (sampler != 0) GL33.glBindSampler(0, sampler);
            if (alternate != null) {
                GL13.glActiveTexture(GL13.GL_TEXTURE1);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, alternateBinding);
                if (alternateSampler != 0) GL33.glBindSampler(1, alternateSampler);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
            }
        }
    }

    public static void pushButton(float x, float y, float offsetX, float offsetY, float scaleX, float scaleY) {
        controlScaleX = scaleX; controlScaleY = scaleY;
        controlOffsetX = x + offsetX - x * scaleX;
        controlOffsetY = y + offsetY - y * scaleY;
        GL11.glPushMatrix();
        GL11.glTranslatef(x + offsetX, y + offsetY, 0);
        GL11.glScalef(scaleX, scaleY, 1);
        GL11.glTranslatef(-x, -y, 0);
    }

    public static void popButton() {
        GL11.glPopMatrix();
        controlScaleX = controlScaleY = 1;
        controlOffsetX = controlOffsetY = 0;
    }

    /** Intersect with the parent's clip, and restore it exactly on pop. */
    public static void clip(float x, float y, float width, float height) {
        float sx = viewportW * scale / logicalWidth, sy = viewportH * scale / logicalHeight;
        int left = viewportX + (int) Math.ceil(x * sx);
        int right = viewportX + (int) Math.floor((x + width) * sx);
        int bottom = viewportY + viewportH - (int) Math.floor((y + offsetY + height) * sy);
        int top = viewportY + viewportH - (int) Math.ceil((y + offsetY) * sy);
        if (GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
            IntBuffer old = queryBuffer();
            GL11.glGetInteger(GL11.GL_SCISSOR_BOX, old);
            left = Math.max(left, old.get(0)); bottom = Math.max(bottom, old.get(1));
            right = Math.min(right, old.get(0) + old.get(2)); top = Math.min(top, old.get(1) + old.get(3));
        }
        GL11.glPushAttrib(GL11.GL_SCISSOR_BIT);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(left, bottom, Math.max(0, right - left), Math.max(0, top - bottom));
    }

    public static void unclip() { GL11.glPopAttrib(); }

    private static void color(int argb, float coverage) {
        GL11.glColor4f(((argb >>> 16) & 255) / 255f, ((argb >>> 8) & 255) / 255f,
            (argb & 255) / 255f, ((argb >>> 24) & 255) / 255f * opacity * coverage);
    }

    public static void rect(int left, int top, int right, int bottom, int color) {
        round(left, top, right - left, bottom - top, 0, color);
    }

    public static void round(float x, float y, float w, float h, float radius, int argb) {
        if (w <= 0 || h <= 0) return;
        float r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        color(argb, 1);
        if (r < 0.1f) {
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(x, y); GL11.glVertex2f(x, y + h);
            GL11.glVertex2f(x + w, y + h); GL11.glVertex2f(x + w, y);
            GL11.glEnd(); return;
        }
        outline(x, y, w, h, r, r, argb, false);
    }

    public static void roundHeader(float x, float y, float w, float h, float topRadius, float bottomRadius, int argb) {
        outline(x, y, w, h, topRadius, bottomRadius, argb, false);
    }

    public static void circle(float x, float y, float diameter, int argb) {
        capsule(x, y, diameter, diameter, diameter / 2, argb);
    }

    /** A directional inner reflection for a solid circular control. */
    public static void circleRim(float cx, float cy, float radius, float aimX, float aimY, float strength) {
        if (strength <= 0.001f || radius <= 2) return;
        float length = Math.max(3, (float)Math.hypot(aimX, aimY));
        float inner = radius - 1.8f, outer = radius - 0.4f;
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
        for (int step = 0; step <= OUTLINE_SAMPLES; step++) {
            int index = step % OUTLINE_SAMPLES;
            float dx = CIRCLE_X[index], dy = CIRCLE_Y[index];
            float facing = Math.max(0, (dx * aimX + dy * aimY) / length);
            float reflection = 0.10f + 0.70f * facing * facing;
            color(0x66FFF3ED, strength * reflection);
            GL11.glVertex2f(cx + dx * outer, cy + dy * outer);
            color(0x66FFF3ED, 0);
            GL11.glVertex2f(cx + dx * inner, cy + dy * inner);
        }
        GL11.glEnd();
    }

    /** A round-ended control using the same circular-arc contour as its glass state. */
    public static void capsule(float x, float y, float w, float h, float radius, int argb) {
        if (w <= 0 || h <= 0) return;
        float r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        outline(x, y, w, h, r, r, argb, true);
    }

    /** Thin directional reflection following the continuous panel contour. */
    public static void rim(float x, float y, float w, float h, float radius, int argb) {
        if (w <= 0 || h <= 0 || (argb >>> 24) == 0) return;
        float r = Math.min(radius, Math.min(w, h) / 2);
        float pixel = 1f / Math.max(0.1f, Math.min(viewportW * scale / logicalWidth,
            viewportH * scale / logicalHeight));
        float inset = Math.min(pixel*1.55f, r / 3);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
        boolean pill = r >= Math.min(w,h)/2 - 0.01f;
        for (int i = 0; i <= OUTLINE_SAMPLES; i++) {
            int point = i % OUTLINE_SAMPLES;
            float light = 0.68f - 0.24f * CORNER_Y[point] - 0.08f * CORNER_X[point];
            color(argb, light);
            edge(x, y, w, h, r, r, i, 0, pill);
            color(argb, 0);
            edge(x + inset, y + inset, w - 2*inset, h - 2*inset, r-inset, r-inset, i, 0, pill);
        }
        GL11.glEnd();
    }

    private static void outline(float x, float y, float w, float h, float topRadius, float bottomRadius,
            int argb, boolean circle) {
        // Center antialiasing on circular-arc control edges so their visible bounds match the lens.
        float fringe = 1f / Math.max(0.1f, Math.min(viewportW * scale * controlScaleX / logicalWidth,
            viewportH * scale * controlScaleY / logicalHeight));
        float inset = circle ? Math.min(fringe / 2, Math.min(topRadius, bottomRadius)) : 0;
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        color(argb, 1);
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glVertex2f(x + w / 2, y + h / 2);
        for (int i = 0; i <= OUTLINE_SAMPLES; i++) edge(x, y, w, h, topRadius, bottomRadius, i, -inset, circle);
        GL11.glEnd();
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
        for (int i = 0; i <= OUTLINE_SAMPLES; i++) {
            color(argb, 1); edge(x, y, w, h, topRadius, bottomRadius, i, -inset, circle);
            color(argb, 0); edge(x, y, w, h, topRadius, bottomRadius, i, fringe - inset, circle);
        }
        GL11.glEnd();
    }

    // A superellipse has zero curvature where the corner touches each straight edge.
    private static float continuousAxis(double value) {
        if (Math.abs(value) < 1e-6) return 0;
        return (float)Math.copySign(Math.pow(Math.abs(value), 2.0 / CORNER_EXPONENT), value);
    }

    private static void edge(float x, float y, float w, float h, float topRadius, float bottomRadius,
            int step, float fringe, boolean circle) {
        step %= OUTLINE_SAMPLES;
        int corner = step / CORNER_SAMPLES;
        float r = corner < 2 ? topRadius : bottomRadius;
        float cx = (corner == 0 || corner == 3) ? x + r : x + w - r;
        float cy = corner < 2 ? y + r : y + h - r;
        GL11.glVertex2f(cx + (r + fringe) * (circle ? CIRCLE_X[step] : CORNER_X[step]),
            cy + (r + fringe) * (circle ? CIRCLE_Y[step] : CORNER_Y[step]));
    }

    public static void line(float x1, float y1, float x2, float y2, int argb) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glLineWidth(1.3f);
        color(argb, 1);
        GL11.glBegin(GL11.GL_LINES); GL11.glVertex2f(x1,y1); GL11.glVertex2f(x2,y2); GL11.glEnd();
        GL11.glDisable(GL11.GL_LINE_SMOOTH);
    }

    private static final float[] EYE_OUTLINE=eyePath(false),EYE_PUPIL=eyePath(true);
    private static float[] eyePath(boolean pupil){
        final int samples=64;float[] path=new float[samples*4];
        for(int i=0;i<samples;i++){
            float x,y;
            if(pupil){double angle=i*Math.PI*2/samples;x=10+(float)Math.cos(angle)*2.15f;y=10+(float)Math.sin(angle)*2.15f;}
            else{
                boolean upper=i<samples/2;float t=(i%(samples/2))/(float)(samples/2),u=1-t;
                x=u*u*u*3.35f+3*u*u*t*6.5f+3*u*t*t*13.5f+t*t*t*16.65f;
                y=10+(upper?-1:1)*3*u*t*5.7f;
                if(!upper)x=20-x;
            }
            path[i*4]=x;path[i*4+1]=y;
        }
        for(int i=0;i<samples;i++){
            int a=(i+samples-1)%samples*4,b=(i+1)%samples*4;
            float dx=path[b]-path[a],dy=path[b+1]-path[a+1],length=(float)Math.hypot(dx,dy);
            path[i*4+2]=-dy/length;path[i*4+3]=dx/length;
        }
        return path;
    }
    /** Curved monoline eye, with an interrupted contour beneath the hidden-state slash. */
    public static void eyeIcon(float x,float y,boolean visible,int argb){
        strokeEye(EYE_OUTLINE,x,y,!visible,argb);
        strokeEye(EYE_PUPIL,x,y,!visible,argb);
        if(!visible){
            GL11.glPushMatrix();
            try{GL11.glTranslatef(x+4.65f,y+4.65f,0);GL11.glRotatef(45,0,0,1);
                capsule(-0.525f,-0.525f,16.18f,1.05f,0.525f,argb);}
            finally{GL11.glPopMatrix();}
        }
    }
    private static void strokeEye(float[] path,float x,float y,boolean cut,int argb){
        float pixel=1f/Math.max(0.1f,Math.min(viewportW*scale*controlScaleX/logicalWidth,viewportH*scale*controlScaleY/logicalHeight));
        float core=Math.max(0,0.525f-pixel/2),outer=0.525f+pixel/2;
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        // Core plus two antialias fringes; no driver-dependent wide GL lines or textures.
        for(int band=0;band<3;band++){
            GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
            for(int i=0;i<=path.length/4;i++){
                int p=i%(path.length/4)*4;float px=path[p],py=path[p+1];
                float alpha=cut?Math.max(0,Math.min(1,((float)Math.abs(px-py)*0.7071f-0.85f)/0.45f)):1;
                for(int side=0;side<2;side++){
                    float distance=band==0?(side==0?-core:core):band==1?(side==0?core:outer):(side==0?-outer:-core);
                    color(argb,alpha*(band==0||band==1&&side==0||band==2&&side==1?1:0));
                    GL11.glVertex2f(x+px+path[p+2]*distance,y+py+path[p+3]*distance);
                }
            }
            GL11.glEnd();
        }
    }

    public static void icon(int kind, float x, float y, int color) {
        if (kind == 0) {
            for (int i=0;i<3;i++) { line(x+3,y+4+i*3,x+11,y+4+i*3,color); round(x+(i==1?8:4),y+2.5f+i*3,2.5f,3,1,color); }
        } else if (kind == 1) {
            line(x+3,y+3,x+7,y+2,color); line(x+7,y+2,x+11,y+3,color);
            line(x+3,y+3,x+3,y+7,color); line(x+11,y+3,x+11,y+7,color);
            line(x+3,y+7,x+7,y+12,color); line(x+7,y+12,x+11,y+7,color);
        } else if (kind == 2) {
            line(x+8,y+2,x+4,y+8,color); line(x+4,y+8,x+9,y+6,color); line(x+9,y+6,x+6,y+12,color);
        } else if (kind == 3) {
            for (int row=0;row<2;row++) for (int col=0;col<2;col++) round(x+3+col*5,y+3+row*5,3,3,0.7f,color);
        } else if (kind == 4) {
            line(x+3,y+3,x+11,y+3,color); line(x+3,y+3,x+3,y+9,color); line(x+11,y+3,x+11,y+9,color);
            line(x+11,y+9,x+7,y+9,color); line(x+7,y+9,x+4,y+12,color); line(x+4,y+12,x+4,y+9,color);
            line(x+5,y+6,x+9,y+6,color);
        } else if (kind == 5) {
            round(x+3,y+8,2,3,0.7f,color); round(x+6,y+5,2,6,0.7f,color); round(x+9,y+3,2,8,0.7f,color);
        } else {
            line(x+5,y+2,x+9,y+2,color); line(x+6,y+2,x+6,y+6,color); line(x+8,y+2,x+8,y+6,color);
            line(x+6,y+6,x+3,y+11,color); line(x+8,y+6,x+11,y+11,color); line(x+3,y+11,x+11,y+11,color);
        }
    }

    private static IntBuffer queryBuffer() {
        if (queryValues==null) queryValues=BufferUtils.createIntBuffer(16);
        queryValues.clear();return queryValues;
    }

    private static int uploadTexture(BufferedImage bitmap) {
        return uploadTexture(bitmap, false);
    }

    /** Synchronous GL upload consumes each reusable stripe before it is reused. */
    private static int uploadTexture(BufferedImage bitmap, boolean preserveColor) {
        int width=bitmap.getWidth(),height=bitmap.getHeight();
        if (width<=0 || width>UPLOAD_BYTES/4) throw new IllegalArgumentException("Texture width");
        if (uploadPixels==null) uploadPixels=BufferUtils.createByteBuffer(UPLOAD_BYTES);
        int texture=GL11.glGenTextures();
        if (texture==0) throw new IllegalStateException("No texture name");
        boolean complete=false;
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR);
            GL11.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
            try {
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT,1);
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH,0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS,0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS,0);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA,width,height,0,
                    GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,(ByteBuffer)null);
                int stripeRows=Math.max(1,UPLOAD_BYTES/(width*4));
                for (int row=0;row<height;row+=stripeRows) {
                    int rows=Math.min(stripeRows,height-row);
                    uploadPixels.clear();
                    for (int dy=0;dy<rows;dy++) for (int col=0;col<width;col++) {
                        int argb = bitmap.getRGB(col, row + dy);
                        int rgb = preserveColor ? argb : 0xFFFFFF;
                        uploadPixels.put((byte)(rgb >>> 16)).put((byte)(rgb >>> 8)).put((byte)rgb)
                            .put((byte)(argb >>> 24));
                    }
                    uploadPixels.flip();
                    GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,row,width,rows,
                        GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,uploadPixels);
                }
            } finally { GL11.glPopClientAttrib(); }
            complete=true;return texture;
        } finally { if (!complete) GL11.glDeleteTextures(texture); }
    }

    /** Draw the bundled image in the Config header's current UI pass. */
    static void configLogo(float x, float y, float size) {
        if (configLogoUnavailable) return;
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean textureEnabled = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        ContextCapabilities capabilities = GLContext.getCapabilities();
        int sampler = capabilities.OpenGL33 || capabilities.GL_ARB_sampler_objects
            ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;
        if (sampler != 0) GL33.glBindSampler(0, 0);
        try {
            if (configLogoTexture == 0) {
                BufferedImage bitmap = AdninConfigLogo.read();
                if (bitmap == null) {
                    configLogoUnavailable = true;
                    return;
                }
                int unpack = capabilities.OpenGL21 || capabilities.GL_ARB_pixel_buffer_object
                    ? GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING) : 0;
                try {
                    if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                    configLogoTexture = uploadTexture(bitmap, true);
                } finally {
                    if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
                    bitmap.flush();
                }
            }
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, configLogoTexture);
            color(0xFFFFFFFF, 1);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glTexCoord2f(0, 0); GL11.glVertex2f(x, y);
            GL11.glTexCoord2f(0, 1); GL11.glVertex2f(x, y + size);
            GL11.glTexCoord2f(1, 1); GL11.glVertex2f(x + size, y + size);
            GL11.glTexCoord2f(1, 0); GL11.glVertex2f(x + size, y);
            GL11.glEnd();
        } catch (java.io.IOException | RuntimeException | LinkageError unavailable) {
            configLogoUnavailable = true;
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            if (!textureEnabled) GL11.glDisable(GL11.GL_TEXTURE_2D);
            if (sampler != 0) GL33.glBindSampler(0, sampler);
        }
    }

    /** Client/render thread only, with its current GL context; used on close/world change. */
    public static void releaseTextures() {
        if (glassProgram != 0) GL20.glDeleteProgram(glassProgram);
        if (blurProgram > 0) GL20.glDeleteProgram(blurProgram);
        if (resolveFramebuffer != 0) {
            GL30.glDeleteFramebuffers(resolveFramebuffer);
            resolveFramebuffer = 0;
        }
        SCENE.release(); CONTROL.release(); TAB_ALTERNATE.release();
        BLUR_HORIZONTAL.release(); BLUR_VERTICAL.release();
        glassProgram = blurProgram = 0;
        captureEnabled = glassUnavailable = false;
        java.util.Iterator<UnicodeText> items=unicode.values().iterator();
        while (items.hasNext()) {
            UnicodeText item=items.next();
            GL11.glDeleteTextures(item.texture);
            unicodeBytes -= (long)item.width*item.height*4;
            items.remove();
        }
        for (int i=0;i<textures.length;i++) if (textures[i]!=0) {
            GL11.glDeleteTextures(textures[i]);textures[i]=0;
        }
        if (configLogoTexture != 0) GL11.glDeleteTextures(configLogoTexture);
        configLogoTexture = 0;
        configLogoUnavailable = false;
        fontFailed=false;
    }

    /** Client/render thread only. Release names before dropping the Java scratch buffers. */
    public static void dispose() {
        releaseTextures();uploadPixels=null;queryValues=null;blurWeights=null;colorMaskValues=null;
        for (Font[] style : fonts) java.util.Arrays.fill(style,null);
    }

    private static boolean font(int style) {
        if (fontFailed) return false;
        if (textures[style] != 0) return true;
        BufferedImage atlas=null;
        try {
            atlas = new BufferedImage(ATLAS, ATLAS, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = atlas.createGraphics();
            try {
                g.setFont(new Font("Segoe UI", style == 0 ? Font.PLAIN : Font.BOLD, 30).deriveFont(SIZES[style] * 3));
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
                g.setColor(java.awt.Color.WHITE);
                FontMetrics metrics = g.getFontMetrics();
                for (int i = 0; i < GLYPHS.length(); i++) {
                    String glyph = GLYPHS.substring(i, i + 1);
                    advances[style][i] = (float) metrics.getStringBounds(glyph, g).getWidth() / 3;
                    g.setClip(i % COLUMNS * CELL_W, i / COLUMNS * CELL_H, CELL_W, CELL_H);
                    g.drawString(glyph, i % COLUMNS * CELL_W + 3, i / COLUMNS * CELL_H + metrics.getAscent() + 3);
                }
            } finally { g.dispose(); }
            textures[style] = uploadTexture(atlas);
            return true;
        } catch (Throwable unavailable) { fontFailed = true; return false; }
        finally { if (atlas!=null) atlas.flush(); }
    }

    public static float width(String text, int style) {
        if (text == null) return 0;
        if (nonAscii(text)) {
            String plain=FORMAT_CODES.matcher(text).replaceAll("");
            UnicodeText cached=unicode.get(style+":"+plain);
            if (cached!=null) return cached.advance;
            try { return (float)systemFont(style,plain).getStringBounds(plain,FONT_CONTEXT).getWidth()/3; }
            catch (Throwable unavailable) { fontFailed=true;return text.length()*6; }
        }
        if (!font(style)) return text.length() * 6;
        float result = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\u00a7' && i + 1 < text.length()) { i++; continue; }
            int glyph = GLYPHS.indexOf(text.charAt(i));
            result += advances[style][glyph < 0 ? GLYPHS.indexOf('?') : glyph];
        }
        return result;
    }

    public static String fit(String text, float available, int style) {
        if (text == null || available <= 0) return "";
        if (width(text, style) <= available) return text;
        String suffix = "\u2026";
        if (width(suffix, style) > available) return "";
        int end = text.length();
        // Atlas glyphs have nonnegative advances and no shaping. Their prefix
        // widths are monotonic, so binary search returns exactly the old suffix.
        // Formatting codes / shaped Unicode retain the exact reference scan.
        if (text.indexOf('\u00a7') < 0 && !nonAscii(text)) {
            int low = 0, high = end;
            while (low < high) {
                int middle = (low + high + 1) >>> 1;
                if (width(text.substring(0, middle) + suffix, style) > available) high = middle - 1;
                else low = middle;
            }
            end = low;
        } else while (end > 0 && width(text.substring(0, end) + suffix, style) > available) end--;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end) + suffix;
    }

    /** Exact trailing viewport used by editable input fields; never splits a surrogate pair. */
    public static String fitTail(String text, float available, int style) {
        if (text == null || text.isEmpty()) return "";
        if (width(text, style) <= available) return text;
        if (available < 0) return "";
        if (text.indexOf('\u00a7') < 0 && !nonAscii(text)) {
            int low = 0, high = text.length();
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (width(text.substring(middle), style) > available) low = middle + 1;
                else high = middle;
            }
            return text.substring(low);
        }
        while (!text.isEmpty() && width(text, style) > available)
            text = text.substring(text.offsetByCodePoints(0, 1));
        return text;
    }

    public static boolean text(String text, float x, float y, int argb, int style) {
        if (text == null || text.length() == 0) return true;
        if (shadeLabels && (argb>>>24)>128) {
            // Only glyphs cast a shadow. Never paint a rectangle behind clear glass.
            int shade=Math.round((argb>>>24)*0.58f)<<24;
            printGlyphs(text,x,y+0.68f,shade,style);
            printGlyphs(text,x+0.32f,y+0.26f,shade,style);
        }
        return printGlyphs(text,x,y,argb,style);
    }
    private static boolean printGlyphs(String text,float x,float y,int argb,int style) {
        if (nonAscii(text)) return unicodeText(text,x,y,argb,style);
        if (!font(style)) return false;
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[style]);
        color(argb, 1);
        GL11.glBegin(GL11.GL_QUADS);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\u00a7' && i + 1 < text.length()) { i++; continue; }
            int glyph = GLYPHS.indexOf(text.charAt(i));
            if (glyph < 0) glyph = GLYPHS.indexOf('?');
            // Half-pixel insets prevent linear filtering from sampling another cell.
            float u = (glyph % COLUMNS * CELL_W + 0.5f) / ATLAS, v = (glyph / COLUMNS * CELL_H + 0.5f) / ATLAS;
            float u2 = u + (CELL_W - 1f) / ATLAS, v2 = v + (CELL_H - 1f) / ATLAS;
            float left = x - 5f/6, top = y - 5f/6, right = left + (CELL_W - 1f) / 3, bottom = top + (CELL_H - 1f) / 3;
            GL11.glTexCoord2f(u,v); GL11.glVertex2f(left,top);
            GL11.glTexCoord2f(u,v2); GL11.glVertex2f(left,bottom);
            GL11.glTexCoord2f(u2,v2); GL11.glVertex2f(right,bottom);
            GL11.glTexCoord2f(u2,v); GL11.glVertex2f(right,top);
            x += advances[style][glyph];
        }
        GL11.glEnd();
        return true;
    }
}
