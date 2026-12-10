package com.example.autocare.ui

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

/** Coordinates stay in the oriented photo's pixel space while the preview resizes. */
internal class DocumentCropView(context: Context, private val photo: Bitmap) : View(context) {
    private val frame = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val density = resources.displayMetrics.density
    private var active = -1
    private val w = photo.width.toFloat()
    private val h = photo.height.toFloat()
    private val corners = FloatArray(8)

    init {
        // Find sustained contrast along each edge; ignore isolated text and background details.
        fun edge(vertical: Boolean, far: Boolean): Float {
            val length = if (vertical) w else h
            val across = if (vertical) h else w
            var best = 0f
            var position = if (far) .95f else .05f
            for (step in 2..47) {
                val fraction = if (far) 1f - step / 100f else step / 100f
                val delta = max(1f, length / 250f)
                val changes = (2..8).map { index ->
                    val cross = (across * index / 10).toInt()
                    fun pixel(offset: Float): Int {
                        val p = (length * fraction + offset).toInt().coerceIn(0, length.toInt() - 1)
                        return if (vertical) photo.getPixel(p, cross) else photo.getPixel(cross, p)
                    }
                    val a = pixel(-delta)
                    val b = pixel(delta)
                    abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
                }.sorted()
                val score = changes[2].toFloat()
                if (score > max(50f, best)) {
                    position = fraction
                    best = score
                }
            }
            return length * position
        }
        val l = edge(true, false)
        val r = edge(true, true)
        val t = edge(false, false)
        val b = edge(false, true)
        floatArrayOf(l,t,r,t,r,b,l,b).copyInto(corners)
    }

    override fun onDraw(canvas: Canvas) {
        val pad = 12 * density
        val scale = min((width - 2 * pad) / w, (height - 2 * pad) / h)
        if (scale <= 0) return
        frame.set((width - w * scale)/2, (height - h * scale)/2, (width + w * scale)/2, (height + h * scale)/2)
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        canvas.drawBitmap(photo, null, frame, paint)
        val outline = Path()
        val points = (0..3).map { i -> PointF(frame.left + corners[2*i]*scale, frame.top + corners[2*i+1]*scale) }
        points.forEachIndexed { i, p -> if (i == 0) outline.moveTo(p.x,p.y) else outline.lineTo(p.x,p.y) }
        outline.close()
        val mask = Path(outline).apply { addRect(frame, Path.Direction.CW); fillType = Path.FillType.EVEN_ODD }
        paint.color = 0x88000000.toInt()
        canvas.drawPath(mask, paint)
        paint.color = 0xffdc945b.toInt()
        paint.strokeWidth = 2*density
        paint.style = Paint.Style.STROKE
        canvas.drawPath(outline, paint)
        paint.style = Paint.Style.FILL
        points.forEach { canvas.drawCircle(it.x,it.y,7*density,paint) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (frame.isEmpty) return false
        val x = ((event.x-frame.left)*w/frame.width()).coerceIn(0f,w)
        val y = ((event.y-frame.top)*h/frame.height()).coerceIn(0f,h)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> active = (0..3).minBy { hypot(corners[2*it]-x,corners[2*it+1]-y) }
            MotionEvent.ACTION_MOVE -> if (active >= 0) {
                val candidate = corners.copyOf()
                candidate[active*2] = x
                candidate[active*2+1] = y
                if ((0..3).all { i ->
                    val a = i*2; val b = (i+1)%4*2; val c = (i+2)%4*2
                    (candidate[b]-candidate[a])*(candidate[c+1]-candidate[b+1]) -
                        (candidate[b+1]-candidate[a+1])*(candidate[c]-candidate[b]) > w*h*.002f
                }) candidate.copyInto(corners)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> active = -1
        }
        return true
    }

    fun selection() = corners.copyOf()
}
