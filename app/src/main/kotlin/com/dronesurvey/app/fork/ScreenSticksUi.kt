package com.dronesurvey.app.fork

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Authority
import com.dronesurvey.core.Motion
import com.dronesurvey.core.ScreenSticks
import com.dronesurvey.core.StickPositions
import kotlin.math.hypot
import kotlin.math.min

/**
 * One on-screen stick. Codex's VirtualJoystickView (Dec 29), kept close to how it was written: a grab must start at the centre,
 * and the stick snaps back to zero on release, cancel, focus loss, detach or being disabled. The maths moved to core
 * (ScreenSticks.normalize) so it is unit-tested; this view only reports positions, and the automated-sticks guard decides
 * whether anything is sent.
 */
class VirtualJoystickView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var activePointer = MotionEvent.INVALID_POINTER_ID
    private var px = 0f
    private var py = 0f

    /** Right and up are positive, -1 to 1. */
    var onStickChanged: ((x: Float, y: Float) -> Unit)? = null

    var accentColor = Color.rgb(72, 211, 255)
        set(value) { field = value; invalidate() }

    private val baseRadius: Float get() = min(width, height) * 0.46f
    private val thumbRadius: Float get() = min(24f * density, baseRadius * 0.45f)
    private val travelRadius: Float get() = (baseRadius - thumbRadius).coerceAtLeast(1f)

    init {
        isClickable = true
        isFocusable = true
        minimumWidth = (120f * density).toInt()
        minimumHeight = (120f * density).toInt()
        contentDescription = "Virtual flight joystick"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val preferred = (156f * density).toInt()
        setMeasuredDimension(resolveSize(preferred, widthMeasureSpec), resolveSize(preferred, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f; val cy = height / 2f; val radius = baseRadius
        // lighter than Codex's 185 so the height and speed read-out stays readable under the sticks
        paint.style = Paint.Style.FILL; paint.color = Color.argb(110, 10, 18, 26)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f * density
        paint.color = if (isEnabled) Color.argb(220, 220, 232, 240) else Color.argb(110, 220, 232, 240)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.strokeWidth = density; paint.color = Color.argb(130, 255, 255, 255)
        canvas.drawLine(cx - radius, cy, cx + radius, cy, paint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, paint)
        canvas.drawCircle(cx, cy, travelRadius * 0.5f, paint)
        canvas.drawCircle(cx, cy, travelRadius * ScreenSticks.DEAD_ZONE.toFloat(), paint)
        val tx = cx + px * travelRadius; val ty = cy - py * travelRadius
        paint.color = accentColor; paint.strokeWidth = 3f * density
        canvas.drawLine(cx, cy, tx, ty, paint)
        paint.style = Paint.Style.FILL
        paint.color = when {
            activePointer != MotionEvent.INVALID_POINTER_ID -> accentColor
            isEnabled -> Color.rgb(220, 230, 238)
            else -> Color.rgb(90, 100, 108)
        }
        canvas.drawCircle(tx, ty, thumbRadius, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f * density; paint.color = Color.rgb(15, 24, 32)
        canvas.drawCircle(tx, ty, thumbRadius, paint)
        paint.style = Paint.Style.FILL; paint.color = Color.rgb(40, 55, 65)
        canvas.drawCircle(tx, ty, 4f * density, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // a grab must start on the thumb, so a stray touch can't make a sudden move
                if (hypot(event.x - width / 2f, event.y - height / 2f) > thumbRadius) return false
                activePointer = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                set(0f, 0f)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val i = event.findPointerIndex(activePointer)
                if (i < 0) { reset(); return true }
                val (x, y) = ScreenSticks.normalize((event.getX(i) - width / 2f).toDouble(), (height / 2f - event.getY(i)).toDouble(), travelRadius.toDouble())
                set(x.toFloat(), y.toFloat())
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> { if (event.getPointerId(event.actionIndex) == activePointer) reset(); return true }
            MotionEvent.ACTION_UP -> { reset(); performClick(); return true }
            MotionEvent.ACTION_CANCEL -> { reset(); return true }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun set(x: Float, y: Float) { px = x; py = y; onStickChanged?.invoke(x, y); invalidate() }

    fun reset() {
        activePointer = MotionEvent.INVALID_POINTER_ID
        parent?.requestDisallowInterceptTouchEvent(false)
        set(0f, 0f)
    }

    override fun setEnabled(enabled: Boolean) {
        if (!enabled && isEnabled) reset()
        super.setEnabled(enabled)
        invalidate()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) reset()
    }

    override fun onDetachedFromWindow() { reset(); super.onDetachedFromWindow() }
}

/** Each on-screen stick's size, and the pair's height with its label: they sit just above the numbers strip. */
val SCREEN_STICK = 104.dp
val SCREEN_STICKS_TALL = 124.dp

/** True while an on-screen sticks session is on, from the warning until virtual sticks are released. */
fun screenSticksShown(v: AutoSticksView): Boolean =
    v.motion == Motion.Hand && v.auth in setOf(Authority.WARN, Authority.ENABLING, Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE)

/**
 * One labelled on-screen stick. Live only while the guard is tracking; at any other time it is greyed and centred, so nothing
 * held during the 5-second warning can become a jump.
 */
@Composable
fun ScreenStick(label: String, live: Boolean, modifier: Modifier = Modifier, size: Dp = SCREEN_STICK, onChange: (x: Double, y: Double) -> Unit) {
    val p = LocalPalette.current
    val change by rememberUpdatedState(onChange)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = if (live) p.text else p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Box(Modifier.size(size)) {
            AndroidView(
                factory = { ctx -> VirtualJoystickView(ctx).apply { onStickChanged = { x, y -> change(x.toDouble(), y.toDouble()) } } },
                update = { it.isEnabled = live },
                modifier = Modifier.size(size),
            )
        }
    }
}

/** The pair, Mode 2: left turns and climbs, right flies. Reports both sticks together on every change. */
@Composable
fun ScreenStickPair(v: AutoSticksView, leftModifier: Modifier, rightModifier: Modifier, onChange: (StickPositions) -> Unit) {
    if (!screenSticksShown(v)) return
    val live = v.auth == Authority.TRACK
    var s by remember { mutableStateOf(StickPositions.CENTRE) }
    ScreenStick("TURN · CLIMB", live, leftModifier.testTag("screen-stick-left")) { x, y -> s = s.copy(leftX = x, leftY = y); onChange(s) }
    ScreenStick("FLY", live, rightModifier.testTag("screen-stick-right")) { x, y -> s = s.copy(rightX = x, rightY = y); onChange(s) }
}
