package app.fulltilt.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View

/**
 * A slim grip on a screen edge that opens the app drawer. It only fires on a press-and-drag
 * toward the middle of the screen, so a stray tap or a wipe along the edge does nothing.
 */
@SuppressLint("ViewConstructor")
class EdgeHandle(context: Context, private val onOpen: () -> Unit) : View(context) {

    var onLeft = false
        set(value) {
            field = value
            invalidate()
        }

    private val dp = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99000000.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp
    }
    private val pill = RectF()
    private var startX = 0f
    private var fired = false

    val widthPx = (24 * dp).toInt()
    val heightPx = (96 * dp).toInt()

    override fun onDraw(canvas: Canvas) {
        val w = 5 * dp
        val inset = 3 * dp
        val left = if (onLeft) inset else width - inset - w
        pill.set(left, 12 * dp, left + w, height - 12 * dp)
        canvas.drawRoundRect(pill, w / 2, w / 2, fill)
        canvas.drawRoundRect(pill, w / 2, w / 2, outline)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // Keep the system's edge back-gesture from stealing the drag.
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.rawX
                fired = false
            }
            MotionEvent.ACTION_MOVE -> {
                val inward = if (onLeft) e.rawX - startX else startX - e.rawX
                if (!fired && inward > 48 * dp) {
                    fired = true
                    onOpen()
                }
            }
        }
        return true
    }
}
