package app.postfocus.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Half
import app.postfocus.core.blur.BlurModel
import app.postfocus.core.blur.BlurParams
import app.postfocus.core.depth.DepthMap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Rendu GPU (OpenGL ES 3.0, contexte EGL hors écran) du flou à ouverture réglable.
 *
 * Tous les appels GL se font sur UN thread dédié (un contexte EGL n'est utilisable que sur le thread
 * où il est « courant »). Le même objet sert à l'aperçu (basse résolution) et à l'export (pleine
 * résolution) : la taille de sortie est celle de l'image chargée par [setImage].
 */
class GlBlurRenderer(private val context: Context) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "gl-blur") }
    private val dispatcher = executor.asCoroutineDispatcher()

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var imageTex = 0
    private var depthTex = 0
    private var fbo = 0
    private var fboTex = 0
    private var width = 0
    private var height = 0
    private var depthWidth = 1
    private var depthHeight = 1
    private var ready = false
    private var closed = false

    /** Crée le contexte et compile le shader. Lève une exception explicite en cas d'échec. */
    suspend fun init() = withContext(dispatcher) {
        if (ready) return@withContext
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "EGL indisponible sur cet appareil." }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "Initialisation EGL impossible." }

        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "OpenGL ES 3.0 n'est pas disponible sur cet appareil."
        }
        eglContext = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "Création du contexte OpenGL ES 3 impossible." }
        eglSurface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent a échoué." }

        program = buildProgram(readAsset("shaders/blur.vert"), readAsset("shaders/blur.frag"))
        ready = true
    }

    /** Taille maximale d'une texture (limite de la résolution d'export). */
    suspend fun maxTextureSize(): Int = withContext(dispatcher) {
        val v = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, v, 0)
        v[0]
    }

    /** Charge la photo (ARGB_8888 logiciel). La taille de sortie des rendus sera celle de ce bitmap. */
    suspend fun setImage(bitmap: Bitmap) = withContext(dispatcher) {
        if (imageTex != 0) GLES30.glDeleteTextures(1, intArrayOf(imageTex), 0)
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        imageTex = t[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, imageTex)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        checkGl("chargement de la photo")
        width = bitmap.width
        height = bitmap.height
        allocateTarget()
    }

    /** Charge la carte de profondeur (n'a pas besoin d'avoir la même taille que la photo). */
    suspend fun setDepth(depth: DepthMap) = withContext(dispatcher) {
        if (depthTex != 0) GLES30.glDeleteTextures(1, intArrayOf(depthTex), 0)
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        depthTex = t[0]
        depthWidth = depth.width
        depthHeight = depth.height
        val half = ShortBuffer.allocate(depth.data.size)
        for (v in depth.data) half.put(Half.toHalf(v))
        half.rewind()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTex)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R16F, depth.width, depth.height, 0,
            GLES30.GL_RED, GLES30.GL_HALF_FLOAT, half,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        checkGl("chargement de la profondeur")
    }

    private fun allocateTarget() {
        if (fboTex != 0) GLES30.glDeleteTextures(1, intArrayOf(fboTex), 0)
        if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        fboTex = t[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        val f = IntArray(1)
        GLES30.glGenFramebuffers(1, f, 0)
        fbo = f[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboTex, 0)
        check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) {
            "Cible de rendu ${width}×$height refusée par le GPU (image trop grande ?)."
        }
    }

    /**
     * Rend l'image floutée à la taille de la photo chargée.
     * @param samples précision du disque (≈ 40 pour l'aperçu, 96 pour l'export)
     * @param showDepth visualiser la carte de profondeur (zone nette en rouge) au lieu du flou
     */
    suspend fun render(params: BlurParams, samples: Int, showDepth: Boolean = false): Bitmap = withContext(dispatcher) {
        check(ready && imageTex != 0 && depthTex != 0) { "Photo ou profondeur non chargée." }
        val longSide = max(width, height)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(program)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, imageTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uImage"), 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uDepth"), 1)

        fun u(name: String) = GLES30.glGetUniformLocation(program, name)
        GLES30.glUniform2f(u("uSize"), width.toFloat(), height.toFloat())
        GLES30.glUniform2f(u("uDepthSize"), depthWidth.toFloat(), depthHeight.toFloat())
        GLES30.glUniform1f(u("uFocus"), params.focusDepth)
        GLES30.glUniform1f(u("uScale"), BlurModel.blurScalePx(params.fNumber, longSide))
        GLES30.glUniform1f(u("uDead"), BlurModel.deadZone(params.fNumber))
        GLES30.glUniform1f(u("uMaxR"), BlurModel.maxRadiusPx(longSide))
        GLES30.glUniform1f(u("uHighlight"), params.highlightBoost)
        GLES30.glUniform1i(u("uSamples"), samples.coerceIn(1, 256))
        GLES30.glUniform1i(u("uShowDepth"), if (showDepth) 1 else 0)

        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // Rendu par bandes : chaque passe reste courte (évite le « watchdog » GPU sur les grandes images).
        val bandRows = min(height, max(64, 1_500_000 / width))
        val buffer = ByteBuffer.allocateDirect(width * bandRows * 4).order(ByteOrder.nativeOrder())
        val band = if (bandRows < height) Bitmap.createBitmap(width, bandRows, Bitmap.Config.ARGB_8888) else null
        val canvas = if (band != null) Canvas(out) else null
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        var y = 0
        while (y < height) {
            val rows = min(bandRows, height - y)
            GLES30.glScissor(0, y, width, rows)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            buffer.clear()
            GLES30.glReadPixels(0, y, width, rows, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buffer)
            checkGl("rendu")
            buffer.rewind()
            if (band == null) {
                out.copyPixelsFromBuffer(buffer)
            } else if (rows == bandRows) {
                band.copyPixelsFromBuffer(buffer)
                canvas!!.drawBitmap(band, 0f, y.toFloat(), null)
            } else {
                val last = Bitmap.createBitmap(width, rows, Bitmap.Config.ARGB_8888)
                last.copyPixelsFromBuffer(buffer)
                canvas!!.drawBitmap(last, 0f, y.toFloat(), null)
                last.recycle()
            }
            y += rows
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        band?.recycle()
        // Dans le tampon GL, la ligne 0 est le bas de l'image de rendu = le haut de la photo
        // (le shader échantillonne avec vUv.y = 0 en bas, texture chargée ligne 0 = haut) : pas de retournement.
        out
    }

    override fun close() {
        if (closed) return
        closed = true
        executor.execute {
            if (ready) {
                GLES30.glDeleteTextures(3, intArrayOf(imageTex, depthTex, fboTex), 0)
                GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
                GLES30.glDeleteProgram(program)
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, eglSurface)
                EGL14.eglDestroyContext(display, eglContext)
                EGL14.eglTerminate(display)
                ready = false
            }
        }
        executor.shutdown()
    }

    private fun readAsset(path: String): String = context.assets.open(path).bufferedReader().use { it.readText() }

    private fun buildProgram(vertex: String, fragment: String): Int {
        fun compile(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "Erreur de shader : " + GLES30.glGetShaderInfoLog(s) }
            return s
        }
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragment)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "Édition de liens du shader : " + GLES30.glGetProgramInfoLog(p) }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return p
    }

    private fun checkGl(step: String) {
        val e = GLES30.glGetError()
        check(e == GLES30.GL_NO_ERROR) { "Erreur OpenGL 0x${e.toString(16)} pendant : $step" }
    }
}
