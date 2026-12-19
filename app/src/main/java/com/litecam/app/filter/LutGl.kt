package com.litecam.app.filter

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import androidx.core.util.Consumer
import com.litecam.app.camera.LiveEffectProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor

private const val TAG = "LiteCamGL"

/**
 * 預覽的 GPU 濾鏡管線（只在選擇 LUT 時才會掛進 CameraX）：
 * 相機 → SurfaceTexture(OES) → fragment shader（3D LUT，2D 長條貼圖）→ 預覽 Surface。
 * 成品照片不經過這裡，由 LutProcessor 以 CPU 處理。
 */
class LutGlProvider : LiveEffectProvider {
    private val processor = LutSurfaceProcessor()

    override fun createEffect(): CameraEffect = LutEffect(processor)

    override fun update(lut: Lut3D?, strength: Float) = processor.setLut(lut, strength)
}

private class LutEffect(processor: LutSurfaceProcessor) : CameraEffect(
    CameraEffect.PREVIEW,
    processor.executor,
    processor,
    Consumer<Throwable> { Log.e(TAG, "GL effect error", it) }
)

private class LutSurfaceProcessor : SurfaceProcessor {

    private val thread by lazy { HandlerThread("LiteCamGL").also { it.start() } }
    private val handler by lazy { Handler(thread.looper) }
    val executor: Executor = Executor { r -> handler.post(r) }

    // EGL
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE

    // GL objects
    private var program = 0
    private var locTexMat = 0
    private var locCam = 0
    private var locLut = 0
    private var locSize = 0
    private var locStrength = 0
    private var locUseLut = 0
    private var lutTex = 0
    private var uploadedLut: Lut3D? = null

    // 輸入／輸出
    private var camTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var output: SurfaceOutput? = null
    private var outEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    @Volatile private var wantedLut: Lut3D? = null
    @Volatile private var wantedStrength = 1f

    private val texMatrix = FloatArray(16)
    private val outMatrix = FloatArray(16)

    private val vertexBuf: FloatBuffer = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val texBuf: FloatBuffer = floatBuffer(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

    fun setLut(lut: Lut3D?, strength: Float) {
        wantedLut = lut
        wantedStrength = strength
    }

    // ---------------- SurfaceProcessor（都在 GL 執行緒呼叫）----------------

    override fun onInputSurface(request: SurfaceRequest) {
        try {
            ensureEgl()
            makeCurrent(pbuffer)
            if (program == 0) initGl()

            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            val texId = ids[0]
            camTex = texId
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(texId)
            st.setDefaultBufferSize(request.resolution.width, request.resolution.height)
            val surface = Surface(st)
            surfaceTexture = st
            inputSurface = surface
            st.setOnFrameAvailableListener({ drawFrame() }, handler)

            request.provideSurface(surface, executor) {
                // 相機端釋放了這個輸入：只回收這次建立的資源，避免誤刪重新綁定後的新貼圖
                runCatching {
                    makeCurrent(pbuffer)
                    st.setOnFrameAvailableListener(null)
                    surface.release()
                    st.release()
                    GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
                }
                if (surfaceTexture === st) { surfaceTexture = null; inputSurface = null; camTex = 0 }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "onInputSurface failed", e)
            request.willNotProvideSurface()
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        try {
            ensureEgl()
            var eglSurface = EGL14.EGL_NO_SURFACE
            val surface = surfaceOutput.getSurface(executor) {
                // 預覽端要求關閉輸出：只銷毀這次建立的 EGLSurface，避免誤刪新建立的輸出
                runCatching {
                    makeCurrent(pbuffer)
                    if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
                }
                if (outEglSurface == eglSurface) outEglSurface = EGL14.EGL_NO_SURFACE
                if (output === surfaceOutput) output = null
                surfaceOutput.close()
            }
            eglSurface = EGL14.eglCreateWindowSurface(display, config!!, surface, intArrayOf(EGL14.EGL_NONE), 0)
            outEglSurface = eglSurface
            output = surfaceOutput
        } catch (e: Throwable) {
            Log.e(TAG, "onOutputSurface failed", e)
            surfaceOutput.close()
        }
    }

    // ---------------- 繪製 ----------------

    private fun drawFrame() {
        val st = surfaceTexture ?: return
        try {
            val out = output
            val target = if (out != null && outEglSurface != EGL14.EGL_NO_SURFACE) outEglSurface else pbuffer
            makeCurrent(target)
            st.updateTexImage()          // 一定要消耗掉這一幀
            if (out == null || target == pbuffer) return

            st.getTransformMatrix(texMatrix)
            out.updateTransformMatrix(outMatrix, texMatrix)   // 含旋轉與 ViewPort 裁切

            GLES20.glViewport(0, 0, out.size.width, out.size.height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)

            // LUT 貼圖（有變更才上傳）
            val lut = wantedLut
            if (lut !== uploadedLut) { uploadLut(lut); uploadedLut = lut }

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
            GLES20.glUniform1i(locCam, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
            GLES20.glUniform1i(locLut, 1)

            GLES20.glUniformMatrix4fv(locTexMat, 1, false, outMatrix, 0)
            GLES20.glUniform1f(locUseLut, if (lut != null) 1f else 0f)
            GLES20.glUniform1f(locSize, (lut?.size ?: 2).toFloat())
            GLES20.glUniform1f(locStrength, wantedStrength.coerceIn(0f, 1f))

            val aPos = GLES20.glGetAttribLocation(program, "aPos")
            val aTex = GLES20.glGetAttribLocation(program, "aTex")
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 8, vertexBuf)
            GLES20.glEnableVertexAttribArray(aTex)
            GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 8, texBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aTex)

            EGLExt.eglPresentationTimeANDROID(display, outEglSurface, st.timestamp)
            EGL14.eglSwapBuffers(display, outEglSurface)
        } catch (e: Throwable) {
            Log.e(TAG, "drawFrame failed", e)
        }
    }

    /** 把 size³ 的表排成 (size*size)×size 的 2D 長條：x = b*size + r，y = g。 */
    private fun uploadLut(lut: Lut3D?) {
        if (lut == null) return
        val n = lut.size
        val bmp = Bitmap.createBitmap(n * n, n, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(n * n * n)
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val src = ((b * n + g) * n + r) * 3
            val rr = (lut.data[src].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val gg = (lut.data[src + 1].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val bb = (lut.data[src + 2].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            pixels[g * (n * n) + b * n + r] = Color.rgb(rr, gg, bb)
        }
        bmp.setPixels(pixels, 0, n * n, 0, 0, n * n, n)

        if (lutTex == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            lutTex = ids[0]
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
    }

    // ---------------- EGL / GL 初始化 ----------------

    private fun ensureEgl() {
        if (display != EGL14.EGL_NO_DISPLAY) return
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize failed" }

        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) { "no EGL config" }
        config = configs[0]

        context = EGL14.eglCreateContext(
            display, config!!, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        pbuffer = EGL14.eglCreatePbufferSurface(
            display, config!!, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
        )
    }

    private fun makeCurrent(surface: EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
    }

    private fun initGl() {
        val vs = """
            attribute vec4 aPos;
            attribute vec2 aTex;
            uniform mat4 uTexMat;
            varying vec2 vTex;
            void main() {
                gl_Position = aPos;
                vTex = (uTexMat * vec4(aTex, 0.0, 1.0)).xy;
            }
        """.trimIndent()
        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 vTex;
            uniform samplerExternalOES uCam;
            uniform sampler2D uLut;
            uniform float uSize;
            uniform float uStrength;
            uniform float uUseLut;
            void main() {
                vec4 c = texture2D(uCam, vTex);
                if (uUseLut > 0.5) {
                    float n = uSize;
                    vec3 col = clamp(c.rgb, 0.0, 1.0);
                    float b = col.b * (n - 1.0);
                    float b0 = floor(b);
                    float b1 = min(b0 + 1.0, n - 1.0);
                    float f = b - b0;
                    float y = (col.g * (n - 1.0) + 0.5) / n;
                    float rx = col.r * (n - 1.0) + 0.5;
                    vec3 l0 = texture2D(uLut, vec2((b0 * n + rx) / (n * n), y)).rgb;
                    vec3 l1 = texture2D(uLut, vec2((b1 * n + rx) / (n * n), y)).rgb;
                    c.rgb = mix(c.rgb, mix(l0, l1, f), uStrength);
                }
                gl_FragColor = vec4(c.rgb, 1.0);
            }
        """.trimIndent()

        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, v)
        GLES20.glAttachShader(program, f)
        GLES20.glLinkProgram(program)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] == GLES20.GL_TRUE) { "link failed: " + GLES20.glGetProgramInfoLog(program) }

        locTexMat = GLES20.glGetUniformLocation(program, "uTexMat")
        locCam = GLES20.glGetUniformLocation(program, "uCam")
        locLut = GLES20.glGetUniformLocation(program, "uLut")
        locSize = GLES20.glGetUniformLocation(program, "uSize")
        locStrength = GLES20.glGetUniformLocation(program, "uStrength")
        locUseLut = GLES20.glGetUniformLocation(program, "uUseLut")
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] == GLES20.GL_TRUE) { "shader compile failed: " + GLES20.glGetShaderInfoLog(s) }
        return s
    }
}

private fun floatBuffer(a: FloatArray): FloatBuffer =
    ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(a); position(0)
    }
