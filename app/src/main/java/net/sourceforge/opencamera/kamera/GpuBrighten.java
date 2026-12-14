package net.sourceforge.opencamera.kamera;

import android.content.Context;
import android.graphics.Bitmap;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLES31;
import android.preference.PreferenceManager;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** Akıllı fotoğrafın son adımı (gürültü süzgeci + keskinleştirme + parlaklık) için GPU yolu.
 *  Open Camera'nın JavaImageFunctionsHDR.AvgBrightenApplyFunction hesabının birebir aynısı, sadece ekran kartında.
 *  Görüntü şeritler hâlinde işlenir (bellek sınırı için). Herhangi bir sorun olursa false döner ve
 *  çağıran eski (işlemci) yola geçer.
 */
public final class GpuBrighten {
    private static final String TAG = "GpuBrighten";
    public static final String PREF = "kamera_gpu";
    private static final int STRIP = 256;   // satır
    private static final int HALO = 2;      // süzgeç yarıçapı

    private GpuBrighten() {
    }

    public static boolean enabled(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF, true);
    }

    /** Son hata (kayıtta göstermek için). */
    public static volatile String lastError = null;

    /** Kamera: renk doygunluğu çarpanı (1 = değişmez). Birleştirmeden önce ImageSaver ayarlar; ön kamerada biraz kısılır. */
    public static volatile float saturation = 1.0f;

    /** İşlemci yolu için aynı doygunluk ayarı (GPU kullanılamadığında). */
    public static void desaturate(Bitmap bm, float sat) {
        if( sat == 1.0f )
            return;
        int w = bm.getWidth(), h = bm.getHeight();
        int [] row = new int[w];
        for(int y = 0; y < h; y++) {
            bm.getPixels(row, 0, w, 0, y, w, 1);
            for(int x = 0; x < w; x++) {
                int c = row[x];
                float r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                float yl = 0.299f * r + 0.587f * g + 0.114f * b;
                int nr = Math.max(0, Math.min(255, (int)(yl + sat * (r - yl) + 0.5f)));
                int ng = Math.max(0, Math.min(255, (int)(yl + sat * (g - yl) + 0.5f)));
                int nb = Math.max(0, Math.min(255, (int)(yl + sat * (b - yl) + 0.5f)));
                row[x] = (c & 0xff000000) | (nr << 16) | (ng << 8) | nb;
            }
            bm.setPixels(row, 0, w, 0, y, w, 1);
        }
    }

    private static final String SHADER =
            "#version 310 es\n" +
            "precision highp float;\n" +
            "precision highp int;\n" +
            "layout(local_size_x = 16, local_size_y = 16) in;\n" +
            "layout(std430, binding = 0) readonly buffer InBuf { float pin[]; };\n" +
            "layout(std430, binding = 1) writeonly buffer OutBuf { uint pout[]; };\n" +
            "uniform int u_width;\n" +
            "uniform int u_height;\n" +
            "uniform int u_in_y0;\n" +
            "uniform int u_out_y0;\n" +
            "uniform int u_out_h;\n" +
            "uniform float u_median;\n" +
            "uniform float u_black;\n" +
            "uniform float u_white;\n" +
            "uniform float u_low_x;\n" +
            "uniform float u_mid_x;\n" +
            "uniform float u_gain_A;\n" +
            "uniform float u_gain_B;\n" +
            "uniform float u_lut[256];\n" +
            "uniform float u_sat;\n" +
            "vec3 px(int x, int y) {\n" +
            "    int i = ((y - u_in_y0) * u_width + x) * 3;\n" +
            "    return vec3(pin[i], pin[i + 1], pin[i + 2]);\n" +
            "}\n" +
            "vec4 pl(vec3 c) { return vec4(c, max(max(c.r, c.g), c.b)); }\n" +
            "void main() {\n" +
            "    int x = int(gl_GlobalInvocationID.x);\n" +
            "    int ly = int(gl_GlobalInvocationID.y);\n" +
            "    if( x >= u_width || ly >= u_out_h ) return;\n" +
            "    int y = u_out_y0 + ly;\n" +
            "    int width = u_width;\n" +
            "    int height = u_height;\n" +
            "    vec3 c0 = px(x, y);\n" +
            "    float fr = c0.r, fg = c0.g, fb = c0.b;\n" +
            // medyan (Open Camera'daki ağın aynısı)
            "    if( x > 0 && x < width-1 && y > 0 && y < height-1 ) {\n" +
            "        vec4 p0 = pl(px(x, y-1));\n" +
            "        vec4 p1 = pl(px(x-1, y));\n" +
            "        vec4 p2 = pl(vec3(fr, fg, fb));\n" +
            "        vec4 p3 = pl(px(x+1, y));\n" +
            "        vec4 p4 = pl(px(x, y+1));\n" +
            "        vec4 t;\n" +
            "        if( p0.w > p1.w ) { t = p0; p0 = p1; p1 = t; }\n" +
            "        if( p3.w > p4.w ) { t = p3; p3 = p4; p4 = t; }\n" +
            "        if( p0.w > p3.w ) { t = p0; p0 = p3; p3 = t; t = p1; p1 = p4; p4 = t; }\n" +
            "        if( p1.w > p2.w ) {\n" +
            "            if( p2.w > p3.w ) {\n" +
            "                if( p2.w > p4.w ) { t = p2; p2 = p4; p4 = t; }\n" +
            "            }\n" +
            "            else {\n" +
            "                if( p1.w > p3.w ) { t = p2; p2 = p3; p3 = t; }\n" +
            "                else { t = p2; p2 = p1; p1 = t; }\n" +
            "            }\n" +
            "        }\n" +
            "        else {\n" +
            "            if( p1.w > p3.w ) {\n" +
            "                if( p1.w > p4.w ) { t = p2; p2 = p4; p4 = t; }\n" +
            "                else { t = p2; p2 = p1; p1 = t; }\n" +
            "            }\n" +
            "            else {\n" +
            "                if( p2.w > p3.w ) { t = p2; p2 = p3; p3 = t; }\n" +
            "            }\n" +
            "        }\n" +
            "        fr = (1.0 - u_median) * fr + u_median * p2.r;\n" +
            "        fg = (1.0 - u_median) * fg + u_median * p2.g;\n" +
            "        fb = (1.0 - u_median) * fb + u_median * p2.b;\n" +
            "    }\n" +
            // kenar korumalı yumuşatma (5x5)
            "    {\n" +
            "        float old_value = fg;\n" +
            "        float sum_fr = 0.0, sum_fg = 0.0, sum_fb = 0.0;\n" +
            "        int radius = 2;\n" +
            "        int count = 0;\n" +
            "        int sx = (x >= radius) ? x-radius : 0;\n" +
            "        int ex = (x < width-radius) ? x+radius : width-1;\n" +
            "        int sy = (y >= radius) ? y-radius : 0;\n" +
            "        int ey = (y < height-radius) ? y+radius : height-1;\n" +
            "        for(int cy = sy; cy <= ey; cy++) {\n" +
            "            for(int cx = sx; cx <= ex; cx++) {\n" +
            "                vec3 tc = px(cx, cy);\n" +
            "                float this_fr = tc.r, this_fg = tc.g, this_fb = tc.b;\n" +
            "                float this_value = this_fg;\n" +
            "                if( this_value > 0.5 ) {\n" +
            "                    float scale = old_value / this_value;\n" +
            "                    this_fr *= scale;\n" +
            "                    this_fg *= scale;\n" +
            "                    this_fb *= scale;\n" +
            "                }\n" +
            "                float diff_r = fr - this_fr;\n" +
            "                float diff_g = fg - this_fg;\n" +
            "                float diff_b = fb - this_fb;\n" +
            "                float L = diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;\n" +
            "                float weight = L / (L + 32.0);\n" +
            "                this_fr = this_fr + weight * diff_r;\n" +
            "                this_fg = this_fg + weight * diff_g;\n" +
            "                this_fb = this_fb + weight * diff_b;\n" +
            "                sum_fr += this_fr;\n" +
            "                sum_fg += this_fg;\n" +
            "                sum_fb += this_fb;\n" +
            "                count++;\n" +
            "            }\n" +
            "        }\n" +
            "        fr = sum_fr / float(count);\n" +
            "        fg = sum_fg / float(count);\n" +
            "        fb = sum_fb / float(count);\n" +
            "    }\n" +
            // keskinleştirme (3x3)
            "    if( x >= 1 && x < width-1 && y >= 1 && y < height-1 ) {\n" +
            "        vec3 n00 = px(x-1, y-1), n10 = px(x, y-1), n20 = px(x+1, y-1);\n" +
            "        vec3 n01 = px(x-1, y), n21 = px(x+1, y);\n" +
            "        vec3 n02 = px(x-1, y+1), n12 = px(x, y+1), n22 = px(x+1, y+1);\n" +
            "        float blurred_fr = (n00.r + n10.r + n20.r + n01.r + 8.0*fr + n21.r + n02.r + n12.r + n22.r)/16.0;\n" +
            "        float blurred_fg = (n00.g + n10.g + n20.g + n01.g + 8.0*fg + n21.g + n02.g + n12.g + n22.g)/16.0;\n" +
            "        float blurred_fb = (n00.b + n10.b + n20.b + n01.b + 8.0*fb + n21.b + n02.b + n12.b + n22.b)/16.0;\n" +
            "        float shift_fr = 1.5 * (fr - blurred_fr);\n" +
            "        float shift_fg = 1.5 * (fg - blurred_fg);\n" +
            "        float shift_fb = 1.5 * (fb - blurred_fb);\n" +
            "        if( shift_fr*shift_fr + shift_fg*shift_fg + shift_fb*shift_fb > 64.0 ) {\n" +
            "            fr += shift_fr;\n" +
            "            fg += shift_fg;\n" +
            "            fb += shift_fb;\n" +
            "        }\n" +
            "        fr = max(0.0, min(255.0, fr));\n" +
            "        fg = max(0.0, min(255.0, fg));\n" +
            "        fb = max(0.0, min(255.0, fb));\n" +
            "    }\n" +
            // siyah seviyesi + parlaklık
            "    fr = fr - u_black; fg = fg - u_black; fb = fb - u_black;\n" +
            "    fr *= u_white; fg *= u_white; fb *= u_white;\n" +
            "    fr = max(0.0, min(255.0, fr));\n" +
            "    fg = max(0.0, min(255.0, fg));\n" +
            "    fb = max(0.0, min(255.0, fb));\n" +
            "    float value = max(max(fr, fg), fb);\n" +
            "    if( value <= u_low_x ) {\n" +
            "    }\n" +
            "    else if( value <= u_mid_x ) {\n" +
            "        float scale = (u_gain_A + u_gain_B / value);\n" +
            "        fr *= scale; fg *= scale; fb *= scale;\n" +
            "    }\n" +
            "    else {\n" +
            "        float gamma_scale = u_lut[int(value + 0.5)];\n" +
            "        fr *= gamma_scale; fg *= gamma_scale; fb *= gamma_scale;\n" +
            "    }\n" +
            "    if( u_sat != 1.0 ) {\n" +
            "        float yl = 0.299 * fr + 0.587 * fg + 0.114 * fb;\n" +
            "        fr = yl + u_sat * (fr - yl); fg = yl + u_sat * (fg - yl); fb = yl + u_sat * (fb - yl);\n" +
            "    }\n" +
            "    int r = clamp(int(fr + 0.5), 0, 255);\n" +
            "    int g = clamp(int(fg + 0.5), 0, 255);\n" +
            "    int b = clamp(int(fb + 0.5), 0, 255);\n" +
            "    pout[ly * width + x] = (255u << 24) | (uint(r) << 16) | (uint(g) << 8) | uint(b);\n" +
            "}\n";

    /** @return true: çıktı bitmap'i dolduruldu. false: GPU kullanılamadı, işlemci yoluna geç. */
    public static boolean run(float [] in, int width, int height, float gain, float gamma, float low_x, float mid_x, float max_x,
                              float median_strength, float black_level, Bitmap out) {
        lastError = null;
        EGLDisplay display = EGL14.EGL_NO_DISPLAY;
        EGLContext ctx = EGL14.EGL_NO_CONTEXT;
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        int program = 0;
        int [] bufs = new int[2];
        try {
            // Open Camera ile aynı katsayılar (DROBrightenApplyFunction / AvgBrightenApplyFunction)
            float gain_A, gain_B;
            if( mid_x > low_x ) {
                gain_A = (gain * mid_x - low_x) / (mid_x - low_x);
                gain_B = low_x*mid_x*(1.0f-gain)/ (mid_x - low_x);
            }
            else {
                gain_A = 1.0f;
                gain_B = 0.0f;
            }
            float white_level = 255.0f / (255.0f - black_level);
            float [] lut = new float[256];
            for(int value=0;value<256;value++) {
                float new_value = (float)Math.pow(value/max_x, gamma) * 255.0f;
                float v = new_value / value;
                lut[value] = Float.isNaN(v) || Float.isInfinite(v) ? 0.0f : v;
            }

            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int [] ver = new int[2];
            if( display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, ver, 0, ver, 1) )
                return fail("EGL başlatılamadı");
            int [] attribs = {
                    EGL14.EGL_RENDERABLE_TYPE, 0x40 /* EGL_OPENGL_ES3_BIT_KHR */,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_NONE };
            EGLConfig [] configs = new EGLConfig[1];
            int [] num = new int[1];
            if( !EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) || num[0] == 0 )
                return fail("EGL yapılandırması yok");
            ctx = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                    new int[]{ EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE }, 0);
            if( ctx == EGL14.EGL_NO_CONTEXT )
                return fail("GL bağlamı yok");
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], new int[]{ EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE }, 0);
            if( !EGL14.eglMakeCurrent(display, surface, surface, ctx) )
                return fail("GL bağlamı etkin değil");
            int [] major = new int[1], minor = new int[1];
            GLES30.glGetIntegerv(GLES30.GL_MAJOR_VERSION, major, 0);
            GLES30.glGetIntegerv(GLES30.GL_MINOR_VERSION, minor, 0);
            if( major[0] < 3 || (major[0] == 3 && minor[0] < 1) )
                return fail("GLES " + major[0] + "." + minor[0] + " (3.1 gerekli)");

            int shader = GLES20.glCreateShader(GLES31.GL_COMPUTE_SHADER);
            GLES20.glShaderSource(shader, SHADER);
            GLES20.glCompileShader(shader);
            int [] ok = new int[1];
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0);
            if( ok[0] == 0 ) {
                String log = GLES20.glGetShaderInfoLog(shader);
                GLES20.glDeleteShader(shader);
                return fail("gölgelendirici derlenemedi: " + log);
            }
            program = GLES20.glCreateProgram();
            GLES20.glAttachShader(program, shader);
            GLES20.glLinkProgram(program);
            GLES20.glDeleteShader(shader);
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
            if( ok[0] == 0 )
                return fail("program bağlanamadı: " + GLES20.glGetProgramInfoLog(program));
            GLES20.glUseProgram(program);

            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "u_width"), width);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "u_height"), height);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_median"), median_strength);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_black"), black_level);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_white"), white_level);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_low_x"), low_x);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_mid_x"), mid_x);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_gain_A"), gain_A);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_gain_B"), gain_B);
            GLES20.glUniform1fv(GLES20.glGetUniformLocation(program, "u_lut"), 256, lut, 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "u_sat"), saturation);
            int locInY0 = GLES20.glGetUniformLocation(program, "u_in_y0");
            int locOutY0 = GLES20.glGetUniformLocation(program, "u_out_y0");
            int locOutH = GLES20.glGetUniformLocation(program, "u_out_h");

            int maxInRows = Math.min(height, STRIP + 2*HALO);
            int inFloats = maxInRows * width * 3;
            int outInts = Math.min(height, STRIP) * width;
            GLES20.glGenBuffers(2, bufs, 0);
            GLES20.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufs[0]);
            GLES20.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, inFloats * 4, null, GLES20.GL_DYNAMIC_DRAW);
            GLES20.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufs[1]);
            GLES20.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, outInts * 4, null, GLES30.GL_DYNAMIC_READ);
            GLES30.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 0, bufs[0]);
            GLES30.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 1, bufs[1]);
            if( GLES20.glGetError() != GLES20.GL_NO_ERROR )
                return fail("arabellek ayrılamadı");

            FloatBuffer upload = ByteBuffer.allocateDirect(inFloats * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            int [] rows = new int[outInts];

            for(int y0 = 0; y0 < height; y0 += STRIP) {
                int y1 = Math.min(height, y0 + STRIP);
                int in0 = Math.max(0, y0 - HALO);
                int in1 = Math.min(height, y1 + HALO);
                int n = (in1 - in0) * width * 3;
                upload.clear();
                upload.put(in, in0 * width * 3, n);
                upload.flip();
                GLES20.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufs[0]);
                GLES20.glBufferSubData(GLES31.GL_SHADER_STORAGE_BUFFER, 0, n * 4, upload);
                GLES20.glUniform1i(locInY0, in0);
                GLES20.glUniform1i(locOutY0, y0);
                GLES20.glUniform1i(locOutH, y1 - y0);
                GLES31.glDispatchCompute((width + 15) / 16, (y1 - y0 + 15) / 16, 1);
                GLES31.glMemoryBarrier(GLES31.GL_BUFFER_UPDATE_BARRIER_BIT | GLES31.GL_SHADER_STORAGE_BARRIER_BIT);
                GLES20.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufs[1]);
                int count = (y1 - y0) * width;
                ByteBuffer mapped = (ByteBuffer)GLES30.glMapBufferRange(GLES31.GL_SHADER_STORAGE_BUFFER, 0, count * 4, GLES30.GL_MAP_READ_BIT);
                if( mapped == null )
                    return fail("sonuç okunamadı (hata " + GLES20.glGetError() + ")");
                IntBuffer ib = mapped.order(ByteOrder.nativeOrder()).asIntBuffer();
                ib.get(rows, 0, count);
                GLES30.glUnmapBuffer(GLES31.GL_SHADER_STORAGE_BUFFER);
                out.setPixels(rows, 0, width, 0, y0, width, y1 - y0);
            }
            int err = GLES20.glGetError();
            if( err != GLES20.GL_NO_ERROR )
                return fail("GL hatası " + err);
            return true;
        }
        catch(Throwable e) {
            Log.e(TAG, "GPU brighten failed", e);
            return fail(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        finally {
            try {
                if( ctx != EGL14.EGL_NO_CONTEXT && display != EGL14.EGL_NO_DISPLAY ) {
                    if( bufs[0] != 0 || bufs[1] != 0 )
                        GLES20.glDeleteBuffers(2, bufs, 0);
                    if( program != 0 )
                        GLES20.glDeleteProgram(program);
                }
                if( display != EGL14.EGL_NO_DISPLAY ) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if( surface != EGL14.EGL_NO_SURFACE )
                        EGL14.eglDestroySurface(display, surface);
                    if( ctx != EGL14.EGL_NO_CONTEXT )
                        EGL14.eglDestroyContext(display, ctx);
                }
            }
            catch(Throwable ignored) {
            }
        }
    }

    private static boolean fail(String reason) {
        lastError = reason;
        Log.e(TAG, "GPU yolu kullanılamadı: " + reason);
        return false;
    }
}
