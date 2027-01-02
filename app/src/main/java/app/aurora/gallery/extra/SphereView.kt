package app.aurora.gallery.extra

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Shows a 360° photo from the inside of a sphere. Drag to look around, pinch to zoom. */
@SuppressLint("ViewConstructor")
class SphereView(context: Context, private val picture: Bitmap) : GLSurfaceView(context) {
    @Volatile private var yaw = 0f
    @Volatile private var pitch = 0f
    @Volatile private var field = 75f
    private var lastX = 0f
    private var lastY = 0f
    private var pointer = -1

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            field = (field / detector.scaleFactor).coerceIn(35f, 100f)
            requestRender()
            return true
        }
    })

    init {
        setEGLContextClientVersion(2)
        setRenderer(Sphere())
        renderMode = RENDERMODE_WHEN_DIRTY
        contentDescription = "360 degree photo. Drag to look around."
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointer = event.getPointerId(0)
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val i = event.findPointerIndex(pointer)
                if (i >= 0) {
                    if (!pinch.isInProgress && event.pointerCount == 1) {
                        val degrees = field / height.coerceAtLeast(1)
                        yaw -= (event.getX(i) - lastX) * degrees
                        pitch = (pitch - (event.getY(i) - lastY) * degrees).coerceIn(-90f, 90f)
                        requestRender()
                    }
                    lastX = event.getX(i)
                    lastY = event.getY(i)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Carry on with the finger that stays down, without a jump.
                val stays = if (event.actionIndex == 0) 1 else 0
                pointer = event.getPointerId(stays)
                lastX = event.getX(stays)
                lastY = event.getY(stays)
            }
        }
        return true
    }

    private inner class Sphere : Renderer {
        private val rows = 48
        private val columns = 96
        private var program = 0
        private var aspect = 1f
        private val projection = FloatArray(16)
        private val view = FloatArray(16)
        private val both = FloatArray(16)

        // x, y, z, u, v for a strip of triangles per row.
        private val points = ByteBuffer.allocateDirect(rows * (columns + 1) * 2 * 5 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { buffer ->
            for (row in 0 until rows) for (column in 0..columns) for (edge in 0..1) {
                val u = column.toFloat() / columns
                val v = (row + edge).toFloat() / rows
                val around = (u - 0.5) * 2 * PI
                val down = v * PI
                buffer.put((sin(around) * sin(down)).toFloat())
                buffer.put(cos(down).toFloat())
                buffer.put((-cos(around) * sin(down)).toFloat())
                buffer.put(u)
                buffer.put(v)
            }
        }

        private fun shader(type: Int, source: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, source)
            GLES20.glCompileShader(it)
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, "uniform mat4 m; attribute vec3 p; attribute vec2 t; varying vec2 uv; void main() { uv = t; gl_Position = m * vec4(p, 1.0); }"))
            GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, "precision mediump float; uniform sampler2D s; varying vec2 uv; void main() { gl_FragColor = texture2D(s, uv); }"))
            GLES20.glLinkProgram(program)
            val texture = IntArray(1)
            GLES20.glGenTextures(1, texture, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, height)
            aspect = width.toFloat() / height.coerceAtLeast(1)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            Matrix.perspectiveM(projection, 0, field, aspect, 0.1f, 10f)
            Matrix.setIdentityM(view, 0)
            Matrix.rotateM(view, 0, pitch, 1f, 0f, 0f)
            Matrix.rotateM(view, 0, yaw, 0f, 1f, 0f)
            Matrix.multiplyMM(both, 0, projection, 0, view, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, both, 0)
            val position = GLES20.glGetAttribLocation(program, "p")
            val texture = GLES20.glGetAttribLocation(program, "t")
            points.position(0)
            GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, 20, points)
            points.position(3)
            GLES20.glVertexAttribPointer(texture, 2, GLES20.GL_FLOAT, false, 20, points)
            GLES20.glEnableVertexAttribArray(position)
            GLES20.glEnableVertexAttribArray(texture)
            for (row in 0 until rows) GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, row * (columns + 1) * 2, (columns + 1) * 2)
        }
    }
}
