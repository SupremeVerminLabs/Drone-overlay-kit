package com.dronesurvey.app.fork

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Model3d
import com.dronesurvey.core.Model3dReader
import com.dronesurvey.core.ModelFormatException
import com.dronesurvey.core.ModelKind
import com.dronesurvey.core.UpAxis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.Buffer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// ---------------------------------------------------------------------------------------------------- loading

/** Texture bitmaps decoded off the main thread, handed to the GL thread once (it recycles each after upload). */
private class PendingTextures(map: Map<File, Bitmap>) {
    private val left = HashMap(map)
    @Synchronized fun take(f: File): Bitmap? = left.remove(f)
    @Synchronized fun recycleAll() { left.values.forEach { it.recycle() }; left.clear() }
}

private sealed interface LoadState {
    data object Loading : LoadState
    class Ready(val model: Model3d, val textures: PendingTextures, val notes: List<String>) : LoadState
    class Failed(val message: String) : LoadState
}

private object TextureLoader {
    /** Longest texture side we ask for (GL ES 2 phones all do 4096; bigger ones are shrunk with inSampleSize). */
    const val MAX_SIDE = 4096
    /** Pixels kept for all textures together (RGB 565: 2 bytes each, so about 128 MB). */
    private const val BUDGET_PIXELS = 64L * 1024 * 1024

    fun sampleSize(w: Int, h: Int, perTexturePixels: Long, maxSide: Int): Int {
        var s = 1
        while (max(w, h) / s > maxSide || (w.toLong() / s) * (h.toLong() / s) > perTexturePixels) s *= 2
        return s
    }

    fun decode(f: File, perTexturePixels: Long, maxSide: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) null
        else BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
            inSampleSize = sampleSize(o.outWidth, o.outHeight, perTexturePixels, maxSide)
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    } catch (e: OutOfMemoryError) {
        null
    } catch (e: Exception) {
        null
    }

    /** Decodes every texture the model's groups name. Returns the bitmaps and how many couldn't be read. */
    fun decodeAll(m: Model3d): Pair<Map<File, Bitmap>, Int> {
        val files = m.groups.mapNotNull { it.texture }.distinct()
        if (files.isEmpty()) return emptyMap<File, Bitmap>() to 0
        val per = BUDGET_PIXELS / files.size
        val out = HashMap<File, Bitmap>()
        var failed = 0
        for (f in files) {
            val b = if (f.isFile) decode(f, per, MAX_SIDE) else null
            if (b != null) out[f] = b else failed++
        }
        return out to failed
    }
}

// ---------------------------------------------------------------------------------------------------- camera

/** Orbit camera around the model centre. Touch and buttons change it on the main thread; the GL thread reads it. */
private class OrbitCamera(private val radius: Float, startUp: UpAxis) {
    private var upAxis = startUp
    private var yaw = DEFAULT_YAW
    private var pitch = DEFAULT_PITCH
    private var dist = homeDistance()
    private val target = FloatArray(3)

    private fun homeDistance() = radius / sin(Math.toRadians(FOV / 2.0).toFloat()) * 1.1f

    @Synchronized fun reset() { yaw = DEFAULT_YAW; pitch = DEFAULT_PITCH; dist = homeDistance(); target.fill(0f) }
    @Synchronized fun setUp(u: UpAxis) { upAxis = u; target.fill(0f) }
    @Synchronized fun up(): UpAxis = upAxis

    /** One finger: turn around the up axis and tilt (never past straight down or far below the horizon). */
    @Synchronized fun orbit(dxPx: Float, dyPx: Float, heightPx: Int) {
        val k = 200f / max(1, heightPx)
        yaw -= dxPx * k
        pitch = (pitch + dyPx * k).coerceIn(-10f, 89f)
    }

    /** Two fingers: slide the view so the model follows the fingers. */
    @Synchronized fun pan(dxPx: Float, dyPx: Float, heightPx: Int) {
        val perPx = 2f * dist * tan(Math.toRadians(FOV / 2.0).toFloat()) / max(1, heightPx)
        val d = direction()
        val u = axis(upAxis)
        // forward = -d; right = forward x up; camera up = right x forward
        val rx = -(d[1] * u[2] - d[2] * u[1]); val ry = -(d[2] * u[0] - d[0] * u[2]); val rz = -(d[0] * u[1] - d[1] * u[0])
        val rl = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-6f)
        val r = floatArrayOf(rx / rl, ry / rl, rz / rl)
        val f = floatArrayOf(-d[0], -d[1], -d[2])
        val cu = floatArrayOf(r[1] * f[2] - r[2] * f[1], r[2] * f[0] - r[0] * f[2], r[0] * f[1] - r[1] * f[0])
        for (i in 0..2) target[i] += (-r[i] * dxPx + cu[i] * dyPx) * perPx
        val tl = sqrt(target[0] * target[0] + target[1] * target[1] + target[2] * target[2])
        if (tl > radius * 3f) for (i in 0..2) target[i] *= radius * 3f / tl
    }

    @Synchronized fun zoom(factor: Float) { if (factor > 0f && factor.isFinite()) dist = (dist / factor).coerceIn(radius * 0.01f, radius * 30f) }

    /** From the target toward the eye, unit length. */
    private fun direction(): FloatArray {
        val (a, b, u) = basis(upAxis)
        val y = Math.toRadians(yaw.toDouble()); val p = Math.toRadians(pitch.toDouble())
        val ca = (cos(p) * cos(y)).toFloat(); val cb = (cos(p) * sin(y)).toFloat(); val cu = sin(p).toFloat()
        return FloatArray(3) { a[it] * ca + b[it] * cb + u[it] * cu }
    }

    /** The view matrix alone (for the axis triad overlay); a new array each call. */
    @Synchronized fun viewMatrix(): FloatArray {
        val d = direction()
        val u = axis(upAxis)
        val view = FloatArray(16)
        Matrix.setLookAtM(view, 0, target[0] + d[0] * dist, target[1] + d[1] * dist, target[2] + d[2] * dist, target[0], target[1], target[2], u[0], u[1], u[2])
        return view
    }

    /** Fills [mvp] and the light direction (a headlight from the camera), for this aspect ratio. */
    @Synchronized fun matrices(aspect: Float, mvp: FloatArray, light: FloatArray) {
        val d = direction()
        val u = axis(upAxis)
        val ex = target[0] + d[0] * dist; val ey = target[1] + d[1] * dist; val ez = target[2] + d[2] * dist
        val view = FloatArray(16); val proj = FloatArray(16)
        Matrix.setLookAtM(view, 0, ex, ey, ez, target[0], target[1], target[2], u[0], u[1], u[2])
        val tl = sqrt(target[0] * target[0] + target[1] * target[1] + target[2] * target[2])
        val near = max(dist * 0.02f, radius * 1e-4f)
        val far = max(near * 10f, dist + radius * 2.2f + tl)
        Matrix.perspectiveM(proj, 0, FOV, aspect, near, far)
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)
        light[0] = d[0]; light[1] = d[1]; light[2] = d[2]
    }

    companion object {
        const val FOV = 50f
        const val DEFAULT_YAW = -90f // from the south when Y is north (ODM)
        const val DEFAULT_PITCH = 35f

        fun axis(u: UpAxis): FloatArray = when (u) {
            UpAxis.X -> floatArrayOf(1f, 0f, 0f); UpAxis.Y -> floatArrayOf(0f, 1f, 0f); UpAxis.Z -> floatArrayOf(0f, 0f, 1f)
        }

        /** Two horizontal axes and up, right-handed (a x b = up). */
        fun basis(u: UpAxis): Triple<FloatArray, FloatArray, FloatArray> = when (u) {
            UpAxis.Z -> Triple(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f))
            UpAxis.Y -> Triple(floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f))
            UpAxis.X -> Triple(floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f))
        }
    }
}

/** Point size and colouring, set from Compose and read on the GL thread. */
private class ViewSettings(pointSize: Float, heightColours: Boolean) {
    @Volatile var pointSize = pointSize
    @Volatile var heightColours = heightColours
}

// ---------------------------------------------------------------------------------------------------- renderer

private const val POINT_VS = """
uniform mat4 uMvp;
uniform float uPointSize;
uniform vec3 uUp;
uniform vec2 uRange;
uniform float uHeight;
attribute vec3 aPos;
attribute vec4 aColor;
varying vec4 vColor;
vec3 ramp(float t) {
    vec3 c0 = vec3(0.267, 0.005, 0.329);
    vec3 c1 = vec3(0.231, 0.322, 0.545);
    vec3 c2 = vec3(0.129, 0.569, 0.549);
    vec3 c3 = vec3(0.369, 0.788, 0.384);
    vec3 c4 = vec3(0.992, 0.906, 0.145);
    float s = t * 4.0;
    if (s < 1.0) return mix(c0, c1, s);
    if (s < 2.0) return mix(c1, c2, s - 1.0);
    if (s < 3.0) return mix(c2, c3, s - 2.0);
    return mix(c3, c4, s - 3.0);
}
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    gl_PointSize = uPointSize;
    if (uHeight > 0.5) {
        float t = clamp((dot(aPos, uUp) - uRange.x) / max(uRange.y - uRange.x, 0.000001), 0.0, 1.0);
        vColor = vec4(ramp(0.15 + 0.85 * t), 1.0);
    } else {
        vColor = aColor;
    }
}
"""

private const val POINT_FS = """
precision mediump float;
varying vec4 vColor;
void main() { gl_FragColor = vec4(vColor.rgb, 1.0); }
"""

private const val MESH_VS = """
uniform mat4 uMvp;
uniform vec3 uLight;
uniform vec3 uUp;
uniform vec2 uRange;
attribute vec3 aPos;
attribute vec4 aColor;
attribute vec2 aUv;
attribute vec3 aNormal;
varying vec4 vColor;
varying vec2 vUv;
varying float vShade;
varying float vT;
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    vColor = aColor;
    vUv = aUv;
    vShade = 0.35 + 0.65 * abs(dot(normalize(aNormal), uLight));
    vT = clamp((dot(aPos, uUp) - uRange.x) / max(uRange.y - uRange.x, 0.000001), 0.0, 1.0);
}
"""

private const val MESH_FS = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTex;
uniform float uMode;
uniform vec3 uKd;
varying vec4 vColor;
varying vec2 vUv;
varying float vShade;
varying float vT;
vec3 ramp(float t) {
    vec3 c0 = vec3(0.267, 0.005, 0.329);
    vec3 c1 = vec3(0.231, 0.322, 0.545);
    vec3 c2 = vec3(0.129, 0.569, 0.549);
    vec3 c3 = vec3(0.369, 0.788, 0.384);
    vec3 c4 = vec3(0.992, 0.906, 0.145);
    float s = t * 4.0;
    if (s < 1.0) return mix(c0, c1, s);
    if (s < 2.0) return mix(c1, c2, s - 1.0);
    if (s < 3.0) return mix(c2, c3, s - 2.0);
    return mix(c3, c4, s - 3.0);
}
void main() {
    if (uMode < 0.5) gl_FragColor = vec4(texture2D(uTex, vec2(vUv.x, 1.0 - vUv.y)).rgb, 1.0);
    else if (uMode < 1.5) gl_FragColor = vec4(vColor.rgb * (0.55 + 0.45 * vShade), 1.0);
    else if (uMode < 2.5) gl_FragColor = vec4(uKd * vShade, 1.0);
    else gl_FragColor = vec4(ramp(0.15 + 0.85 * vT) * (0.55 + 0.45 * vShade), 1.0);
}
"""

private const val A_POS = 0
private const val A_COLOR = 1
private const val A_UV = 2
private const val A_NORMAL = 3

private class ModelRenderer(
    private val model: Model3d,
    private val pending: PendingTextures,
    private val cam: OrbitCamera,
    private val settings: ViewSettings,
    private val clear: Int,
    private val onProblem: (String) -> Unit,
) : GLSurfaceView.Renderer {
    private var pointProg = 0
    private var meshProg = 0
    private val vbo = IntArray(4) // positions, colours, uvs, normals
    private val groupTex = IntArray(model.groups.size)
    private val textureIds = ArrayList<Int>()
    private var aspect = 1f
    private val mvp = FloatArray(16)
    private val light = FloatArray(3)
    private var ready = false

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // A new context: every old id is gone with the old one.
        ready = false
        vbo.fill(0); groupTex.fill(0); textureIds.clear()
        try {
            GLES20.glClearColor(((clear shr 16) and 0xFF) / 255f, ((clear shr 8) and 0xFF) / 255f, (clear and 0xFF) / 255f, 1f)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            if (model.kind == ModelKind.POINTS) pointProg = program(POINT_VS, POINT_FS) else meshProg = program(MESH_VS, MESH_FS)
            GLES20.glGenBuffers(4, vbo, 0)
            upload(vbo[0], model.positions)
            model.colors?.let { upload(vbo[1], it) }
            model.uvs?.let { upload(vbo[2], it) }
            model.normals?.let { upload(vbo[3], it) }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            if (GLES20.glGetError() == GLES20.GL_OUT_OF_MEMORY) { onProblem("The phone's graphics memory is full: this model is too big to show."); return }
            loadTextures()
            ready = true
        } catch (e: RuntimeException) {
            onProblem(e.message ?: "The 3D view couldn't start.")
        } catch (e: OutOfMemoryError) {
            onProblem("The phone ran out of memory loading this model.")
        }
    }

    private fun upload(id: Int, data: Buffer) {
        val bytes = when (data) {
            is java.nio.FloatBuffer -> data.limit() * 4
            else -> data.limit()
        }
        val b = when (data) {
            is java.nio.FloatBuffer -> data.duplicate().also { it.position(0) }
            is java.nio.ByteBuffer -> data.duplicate().also { it.position(0) }
            else -> data
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes, b, GLES20.GL_STATIC_DRAW)
    }

    private fun loadTextures() {
        if (model.groups.none { it.texture != null }) return
        val maxSize = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxSize, 0)
        val maxSide = min(TextureLoader.MAX_SIDE, max(1024, maxSize[0]))
        val byFile = HashMap<File, Int>()
        val files = model.groups.mapNotNull { it.texture }.distinct()
        for ((i, g) in model.groups.withIndex()) {
            val f = g.texture ?: continue
            groupTex[i] = byFile.getOrPut(f) {
                // Bitmaps come decoded from the loading step; after a lost context they are decoded again here.
                var bmp = pending.take(f) ?: (if (f.isFile) TextureLoader.decode(f, 64L * 1024 * 1024 / files.size, maxSide) else null)
                if (bmp == null) return@getOrPut 0
                if (max(bmp.width, bmp.height) > maxSide) {
                    val s = maxSide.toFloat() / max(bmp.width, bmp.height)
                    val scaled = Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * s).toInt()), max(1, (bmp.height * s).toInt()), true)
                    if (scaled !== bmp) bmp.recycle()
                    bmp = scaled
                }
                val id = IntArray(1)
                GLES20.glGenTextures(1, id, 0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
                GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                val pow2 = bmp.width and (bmp.width - 1) == 0 && bmp.height and (bmp.height - 1) == 0
                if (pow2) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, if (pow2) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                bmp.recycle()
                if (GLES20.glGetError() == GLES20.GL_OUT_OF_MEMORY) { GLES20.glDeleteTextures(1, id, 0); return@getOrPut 0 }
                textureIds += id[0]
                id[0]
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspect = width.toFloat() / max(1, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (!ready) return
        cam.matrices(aspect, mvp, light)
        if (model.kind == ModelKind.POINTS) drawPoints() else drawMesh()
    }

    private fun attrib(loc: Int, id: Int, size: Int, type: Int, normalized: Boolean) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id)
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, size, type, normalized, 0, 0)
    }

    private fun drawPoints() {
        val p = pointProg
        GLES20.glUseProgram(p)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, "uMvp"), 1, false, mvp, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uPointSize"), settings.pointSize)
        val up = cam.up()
        val a = OrbitCamera.axis(up)
        val i = up.ordinal
        GLES20.glUniform3f(GLES20.glGetUniformLocation(p, "uUp"), a[0], a[1], a[2])
        GLES20.glUniform2f(GLES20.glGetUniformLocation(p, "uRange"), model.min[i], model.max[i])
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uHeight"), if (settings.heightColours || model.colors == null) 1f else 0f)
        attrib(A_POS, vbo[0], 3, GLES20.GL_FLOAT, false)
        if (model.colors != null) attrib(A_COLOR, vbo[1], 4, GLES20.GL_UNSIGNED_BYTE, true)
        else { GLES20.glDisableVertexAttribArray(A_COLOR); GLES20.glVertexAttrib4f(A_COLOR, 0.8f, 0.8f, 0.8f, 1f) }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, model.vertexCount)
    }

    private fun drawMesh() {
        val p = meshProg
        GLES20.glUseProgram(p)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, "uMvp"), 1, false, mvp, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(p, "uLight"), light[0], light[1], light[2])
        val uMode = GLES20.glGetUniformLocation(p, "uMode")
        val uKd = GLES20.glGetUniformLocation(p, "uKd")
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uTex"), 0)
        // relative height colouring (pack 04 frame 23 legend), the same ramp as the point cloud's
        val up = cam.up()
        val ua = OrbitCamera.axis(up)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(p, "uUp"), ua[0], ua[1], ua[2])
        GLES20.glUniform2f(GLES20.glGetUniformLocation(p, "uRange"), model.min[up.ordinal], model.max[up.ordinal])
        val byHeight = settings.heightColours
        attrib(A_POS, vbo[0], 3, GLES20.GL_FLOAT, false)
        if (model.colors != null) attrib(A_COLOR, vbo[1], 4, GLES20.GL_UNSIGNED_BYTE, true)
        else { GLES20.glDisableVertexAttribArray(A_COLOR); GLES20.glVertexAttrib4f(A_COLOR, 0.8f, 0.8f, 0.8f, 1f) }
        if (model.uvs != null) attrib(A_UV, vbo[2], 2, GLES20.GL_FLOAT, false)
        else { GLES20.glDisableVertexAttribArray(A_UV); GLES20.glVertexAttrib2f(A_UV, 0f, 0f) }
        if (model.normals != null) attrib(A_NORMAL, vbo[3], 3, GLES20.GL_FLOAT, false)
        else { GLES20.glDisableVertexAttribArray(A_NORMAL); GLES20.glVertexAttrib3f(A_NORMAL, 0f, 0f, 1f) }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        for ((i, g) in model.groups.withIndex()) {
            if (g.count <= 0) continue
            val tex = groupTex[i]
            when {
                byHeight -> GLES20.glUniform1f(uMode, 3f)
                tex != 0 && model.uvs != null -> { GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); GLES20.glUniform1f(uMode, 0f) }
                model.colors != null -> GLES20.glUniform1f(uMode, 1f)
                else -> {
                    val kd = g.kd
                    GLES20.glUniform1f(uMode, 2f)
                    if (kd != null) GLES20.glUniform3f(uKd, kd.r, kd.g, kd.b) else GLES20.glUniform3f(uKd, 0.75f, 0.75f, 0.72f)
                }
            }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, g.firstCorner, g.count)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    /** Frees the GL objects (call on the GL thread). */
    fun release() {
        ready = false
        if (vbo.any { it != 0 }) GLES20.glDeleteBuffers(4, vbo, 0)
        vbo.fill(0)
        if (textureIds.isNotEmpty()) GLES20.glDeleteTextures(textureIds.size, textureIds.toIntArray(), 0)
        textureIds.clear(); groupTex.fill(0)
        if (pointProg != 0) GLES20.glDeleteProgram(pointProg)
        if (meshProg != 0) GLES20.glDeleteProgram(meshProg)
        pointProg = 0; meshProg = 0
    }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw RuntimeException("The 3D view's shader didn't compile on this phone: $log")
        }
        return s
    }

    private fun program(vs: String, fs: String): Int {
        val v = shader(GLES20.GL_VERTEX_SHADER, vs)
        val f = shader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glBindAttribLocation(p, A_POS, "aPos")
        GLES20.glBindAttribLocation(p, A_COLOR, "aColor")
        GLES20.glBindAttribLocation(p, A_UV, "aUv")
        GLES20.glBindAttribLocation(p, A_NORMAL, "aNormal")
        GLES20.glLinkProgram(p)
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw RuntimeException("The 3D view couldn't start on this phone: $log")
        }
        return p
    }
}

/** RGB 888 with a 24-bit depth buffer if the phone has one, else 16-bit. */
private class DepthConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        for (depth in intArrayOf(24, 16)) {
            val attrs = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, depth,
                EGL10.EGL_RENDERABLE_TYPE, 4 /* EGL_OPENGL_ES2_BIT */, EGL10.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            if (egl.eglChooseConfig(display, attrs, configs, 1, num) && num[0] > 0) configs[0]?.let { return it }
        }
        throw IllegalArgumentException("This phone has no OpenGL ES 2 display mode.")
    }
}

/** The GL view: one finger orbits, two fingers pan, pinch zooms, double-tap resets. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class ModelGlView(ctx: Context, val renderer: ModelRenderer, private val cam: OrbitCamera) : GLSurfaceView(ctx) {
    /** Called on the main thread after a gesture moved the camera (the axis triad follows it). */
    var onCameraChanged: (() -> Unit)? = null
    private var lastX = 0f
    private var lastY = 0f
    private var lastCount = 0
    private val scale = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean { cam.zoom(detector.scaleFactor); requestRender(); onCameraChanged?.invoke(); return true }
    })
    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onDoubleTap(e: MotionEvent): Boolean { cam.reset(); requestRender(); onCameraChanged?.invoke(); return true }
    })

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(DepthConfigChooser())
        preserveEGLContextOnPause = true
        setZOrderMediaOverlay(true)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scale.onTouchEvent(event)
        taps.onTouchEvent(event)
        val skip = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        var fx = 0f
        var fy = 0f
        var n = 0
        for (i in 0 until event.pointerCount) {
            if (i == skip) continue
            fx += event.getX(i); fy += event.getY(i); n++
        }
        if (n > 0) { fx /= n; fy /= n }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> { lastX = fx; lastY = fy; lastCount = n }
            MotionEvent.ACTION_MOVE -> {
                val dx = fx - lastX
                val dy = fy - lastY
                if (n == lastCount) {
                    if (n == 1 && !scale.isInProgress) cam.orbit(dx, dy, height) else if (n >= 2) cam.pan(dx, dy, height)
                    requestRender()
                    onCameraChanged?.invoke()
                }
                lastX = fx; lastY = fy; lastCount = n
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> lastCount = 0
        }
        return true
    }
}

// ---------------------------------------------------------------------------------------------------- screen

/** A viewer control, 48 dp tall. [selected] fills it with the accent; its label always says the state in words. */
@Composable
private fun ViewerButton(
    label: String?, icon: ImageVector?, description: String, enabled: Boolean = true, selected: Boolean = false, minWidth: Dp = 48.dp,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val on = selected && enabled
    val fg = when { !enabled -> p.disabledText; on -> p.onLight; else -> p.text }
    val bg = when { !enabled -> p.surface.copy(alpha = 0.9f); on -> p.accent; else -> p.raised.copy(alpha = 0.95f) }
    val edge = when { !enabled -> p.border.copy(alpha = 0.5f); on -> p.accent; else -> p.border.copy(alpha = 0.7f) }
    Row(
        Modifier.height(48.dp).widthIn(min = minWidth).clip(RoundedCornerShape(8.dp)).background(bg)
            .border(1.5.dp, edge, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = description }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = fg)
        if (label != null) Text(label, color = fg, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** True when the file carries real colour: point or vertex colours, a texture with uvs, or material colours. */
private fun Model3d.hasPhotoColour(): Boolean =
    colors != null || (kind == ModelKind.MESH && ((uvs != null && textureCount > 0) || groups.any { it.kd != null }))

/** The counts line (frames 22-23), from the reader's own numbers: what is drawn and what the file holds. */
private fun Model3d.countLine(): String {
    val noun = if (kind == ModelKind.POINTS) "points" else "triangles"
    val counts = if (shown < total) "Showing ${fullCount(shown)} of ${fullCount(total)} $noun" else "${fullCount(shown)} $noun"
    if (kind == ModelKind.POINTS) return counts
    val t = textureCount
    val what = when {
        t > 0 && uvs != null -> "Textured mesh" + (if (t > 1) " · $t textures" else "")
        colors != null -> "Coloured mesh"
        else -> "Mesh"
    }
    return "$counts · $what"
}

/**
 * Full-screen 3D view of an imported WebODM / Meshroom result (pack 04 frames 22-24). Loads the file off the main thread,
 * then draws it with OpenGL ES 2.0. Never crashes on a bad file: it shows the reason instead. The caller only opens it
 * on the ground (FlyScreen's guard, and ScanFeatures closes it on take-off).
 */
@Composable
fun ModelViewerScreen(entry: ModelEntry, onClose: () -> Unit) {
    val p = LocalPalette.current
    var state by remember(entry.id) { mutableStateOf<LoadState>(LoadState.Loading) }
    LaunchedEffect(entry.id) {
        state = LoadState.Loading
        state = try {
            withContext(Dispatchers.IO) {
                val m = Model3dReader.read(entry.file)
                val (bitmaps, failed) = TextureLoader.decodeAll(m)
                val notes = if (failed > 0) listOf("$failed texture" + (if (failed == 1) "" else "s") + " couldn't load") else emptyList()
                LoadState.Ready(m, PendingTextures(bitmaps), notes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelFormatException) {
            LoadState.Failed(e.message ?: "This file can't be read.")
        } catch (e: OutOfMemoryError) {
            LoadState.Failed("This model is too big for the phone's memory.")
        } catch (e: Throwable) {
            LoadState.Failed("Couldn't open ${entry.name}: ${e.message ?: e.javaClass.simpleName}")
        }
    }
    val s = state
    val ready = s as? LoadState.Ready
    val model = ready?.model
    var glProblem by remember(entry.id) { mutableStateOf<String?>(null) }
    val density = LocalDensity.current.density
    val hasPhoto = model?.hasPhotoColour() == true
    val settings = remember(model) { ViewSettings(max(2f, (density * 1.2f).toInt().toFloat()), heightColours = model != null && !model.hasPhotoColour()) }
    var pointSize by remember(model) { mutableFloatStateOf(settings.pointSize) }
    var heightColours by remember(model) { mutableStateOf(settings.heightColours) }
    var up by remember(model) { mutableStateOf(model?.upGuess ?: UpAxis.Z) }
    val cam = remember(model) { model?.let { OrbitCamera(it.radius, it.upGuess) } }
    val holder = remember(model) { arrayOfNulls<ModelGlView>(1) }
    // bumped whenever the camera moves; only the axis triad reads it, so a drag doesn't recompose the whole screen
    val camTick = remember(model) { mutableIntStateOf(0) }
    fun redraw() { holder[0]?.requestRender(); camTick.intValue++ }
    val showing = model != null && cam != null && glProblem == null

    Box(Modifier.fillMaxSize().background(p.base).testTag("model-viewer")) {
        if (ready != null && cam != null && glProblem == null) {
            ModelGl(ready, cam, settings, onProblem = { glProblem = it }, onView = { v ->
                holder[0] = v
                v?.onCameraChanged = { camTick.intValue++ }
            })
        }
        if (s is LoadState.Loading) {
            // frame 24
            Column(Modifier.align(Alignment.Center).padding(horizontal = 72.dp, vertical = 24.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(ModelIcons04.Cube, null, Modifier.size(48.dp), tint = p.accent)
                Gap(18.dp)
                Text("Loading ${entry.name}…", color = p.text, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Gap(8.dp)
                Text("Large models can take a minute.", color = p.secondary, fontSize = 14.sp, lineHeight = 17.sp, textAlign = TextAlign.Center)
                Gap(18.dp)
                LoadingDots()
            }
            Box(Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp).size(48.dp).clip(RoundedCornerShape(8.dp))
                .background(p.raised).clickable(onClick = onClose).semantics { contentDescription = "Close" }, contentAlignment = Alignment.Center) {
                Icon(DsIcons.Close, null, Modifier.size(22.dp), tint = p.text)
            }
        } else Column(Modifier.fillMaxSize()) {
            // top bar (frames 22-23): close, name / format, the real counts
            Row(Modifier.fillMaxWidth().background(p.base.copy(alpha = 0.92f)).windowInsetsPadding(WindowInsets.displayCutout)
                .heightIn(min = 57.dp).padding(start = 4.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).semantics { contentDescription = "Close" },
                    contentAlignment = Alignment.Center) {
                    Icon(DsIcons.Close, null, Modifier.size(22.dp), tint = p.text)
                }
                Column(Modifier.weight(1f)) {
                    Text("${entry.name} / ${entry.kind}", color = p.text, fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val stats = if (model != null) (listOf(model.countLine()) + model.warnings.filterNot { it.startsWith("Showing ") } + ready?.notes.orEmpty()).joinToString(" · ")
                        else entry.kind
                    Text(stats, color = p.secondary, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text("3D RESULTS / OFFLINE", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (s is LoadState.Failed || glProblem != null) {
                    Column(Modifier.align(Alignment.Center).padding(horizontal = 48.dp, vertical = 16.dp).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(DsIcons.Warn, null, Modifier.size(32.dp), tint = p.caution)
                        Gap(8.dp)
                        Text("Can't show this model", color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Gap(6.dp)
                        Text((s as? LoadState.Failed)?.message ?: glProblem ?: "", color = p.secondary, fontSize = 14.sp, textAlign = TextAlign.Center)
                    }
                }
                if (showing && cam != null) {
                    // proposed overlays: axis triad and the relative height legend
                    CameraTriad(cam, camTick, up, Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.displayCutout).padding(start = 12.dp, bottom = 8.dp))
                    if (heightColours || !hasPhoto) HeightLegend(Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(end = 16.dp))
                }
            }

            if (model != null && cam != null) {
                // bottom bar: Reset, Up, colour mode, point size (points only), gesture hint
                Row(Modifier.fillMaxWidth().background(p.base.copy(alpha = 0.92f)).windowInsetsPadding(WindowInsets.displayCutout)
                    .heightIn(min = 61.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ViewerButton("Reset", null, "Reset view", minWidth = 88.dp) { cam.reset(); redraw() }
                        val upName = if (up == UpAxis.Y) "Y" else if (up == UpAxis.X) "X" else "Z"
                        ViewerButton("Up · $upName", null, "Up axis is $upName, tap to switch between Z and Y", minWidth = 88.dp) {
                            up = if (up == UpAxis.Z) UpAxis.Y else UpAxis.Z
                            cam.setUp(up); cam.reset(); redraw()
                        }
                        val byHeight = heightColours || !hasPhoto
                        ViewerButton(if (byHeight) "Height" else "Photo", null,
                            if (hasPhoto) "Colours: ${if (byHeight) "relative height" else "photo"}, tap to switch" else "Colours: relative height. This file has no photo colours",
                            enabled = hasPhoto, selected = true, minWidth = 104.dp) {
                            heightColours = !heightColours; settings.heightColours = heightColours; redraw()
                        }
                        if (model.kind == ModelKind.POINTS) {
                            Spacer(Modifier.width(8.dp))
                            ViewerButton("−", null, "Smaller points", enabled = pointSize > 1f) {
                                pointSize = max(1f, pointSize - 1f); settings.pointSize = pointSize; redraw()
                            }
                            Text("Points · ${pointSize.toInt()}", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp))
                            ViewerButton("+", null, "Bigger points", enabled = pointSize < 16f) {
                                pointSize = min(16f, pointSize + 1f); settings.pointSize = pointSize; redraw()
                            }
                        }
                    }
                    if (glProblem == null) {
                        Spacer(Modifier.width(12.dp))
                        val points = model.kind == ModelKind.POINTS
                        Text(if (points) "Drag to orbit · Pinch to zoom · Double-tap to reset" else "Drag to orbit · Two fingers to pan · Pinch to zoom · Double-tap to reset",
                            color = p.secondary, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End, modifier = Modifier.widthIn(max = if (points) 200.dp else 300.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraTriad(cam: OrbitCamera, tick: MutableIntState, up: UpAxis, modifier: Modifier) {
    val t = tick.intValue
    val view = remember(cam, t, up) { cam.viewMatrix() }
    AxisTriad(view, t, modifier)
}

@Composable
private fun ModelGl(ready: LoadState.Ready, cam: OrbitCamera, settings: ViewSettings, onProblem: (String) -> Unit, onView: (ModelGlView?) -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val p = LocalPalette.current
    val clear = (((p.base.red * 255).toInt() and 0xFF) shl 16) or (((p.base.green * 255).toInt() and 0xFF) shl 8) or ((p.base.blue * 255).toInt() and 0xFF)
    val view = remember(ready) {
        val main = Handler(Looper.getMainLooper())
        val renderer = ModelRenderer(ready.model, ready.textures, cam, settings, clear) { msg -> main.post { onProblem(msg) } }
        ModelGlView(ctx, renderer, cam)
    }
    DisposableEffect(view, lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_RESUME -> { view.onResume(); view.requestRender() }
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onView(view)
        onDispose {
            lifecycle.removeObserver(obs)
            onView(null)
            // GL objects also go with the context when the view detaches; this frees them sooner if the thread gets to it.
            view.queueEvent { view.renderer.release() }
            ready.textures.recycleAll()
        }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
}
