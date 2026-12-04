package com.example.zombie_map

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.content.withStyledAttributes
import kotlin.math.roundToInt

/**
 * Curseur « glisser pour confirmer » : on fait glisser la pastille jusqu'au bout pour valider.
 * Impossible à déclencher par un simple appui involontaire (en courant, dans la poche…).
 * Avec TalkBack, un double appui suffit.
 */
class SlideToConfirmView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Appelé quand le curseur arrive au bout. */
    var onConfirmed: (() -> Unit)? = null

    private var label: String = ""
    private val density = resources.displayMetrics.density
    private val accent = ContextCompat.getColor(context, R.color.blood)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.night_700) }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = accent
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.ink)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.08f
        typeface = ResourcesCompat.getFont(context, R.font.bebas_neue)
    }
    private val chevrons = AppCompatResources.getDrawable(context, R.drawable.ic_chevrons)!!.mutate().apply {
        setTint(ContextCompat.getColor(context, R.color.night_900))
    }

    private val rect = RectF()
    private var thumbOffset = 0f
    private var dragStartX = 0f
    private var dragStartOffset = 0f
    private var dragging = false
    private var animator: ValueAnimator? = null

    init {
        context.withStyledAttributes(attrs, intArrayOf(android.R.attr.text)) { label = getString(0).orEmpty() }
        contentDescription = label
        isClickable = true
        isFocusable = true
    }

    private val pad get() = 4 * density
    private val thumbRadius get() = height / 2f - pad
    private val maxOffset get() = (width - 2 * pad - 2 * thumbRadius).coerceAtLeast(1f)
    private val progress get() = (thumbOffset / maxOffset).coerceIn(0f, 1f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (DEFAULT_HEIGHT_DP * density).roundToInt()
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val radius = h / 2
        rect.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        // La piste se remplit de rouge derrière la pastille
        fillPaint.alpha = (60 + 120 * progress).toInt()
        rect.set(pad, pad, pad + thumbOffset + 2 * thumbRadius, h - pad)
        canvas.drawRoundRect(rect, thumbRadius, thumbRadius, fillPaint)

        rect.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        // Texte qui s'efface à mesure qu'on glisse
        textPaint.alpha = (255 * (1 - progress)).toInt()
        val textY = h / 2 - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(label, width / 2f + thumbRadius, textY, textPaint)

        val cx = pad + thumbOffset + thumbRadius
        canvas.drawCircle(cx, h / 2, thumbRadius, thumbPaint)
        val icon = (thumbRadius * 1.1f).toInt()
        chevrons.setBounds((cx - icon / 2).toInt(), (h / 2 - icon / 2).toInt(), (cx + icon / 2).toInt(), (h / 2 + icon / 2).toInt())
        chevrons.draw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val cx = pad + thumbOffset + thumbRadius
                // On attrape la pastille (avec un peu de marge), pas la piste
                if (event.x > cx + thumbRadius * 1.5f) return false
                animator?.cancel()
                dragging = true
                dragStartX = event.x
                dragStartOffset = thumbOffset
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                thumbOffset = (dragStartOffset + event.x - dragStartX).coerceIn(0f, maxOffset)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                if (event.actionMasked == MotionEvent.ACTION_UP && progress >= CONFIRM_THRESHOLD) {
                    animateTo(maxOffset) { performClick() }
                } else {
                    animateTo(0f)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Glissé jusqu'au bout, ou double appui avec TalkBack. */
    override fun performClick(): Boolean {
        super.performClick()
        val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        if (progress >= CONFIRM_THRESHOLD || accessibility.isTouchExplorationEnabled) {
            onConfirmed?.invoke()
        }
        return true
    }

    /** Remet la pastille au départ (à l'ouverture de l'écran de pause). */
    fun reset() {
        animator?.cancel()
        dragging = false
        thumbOffset = 0f
        invalidate()
    }

    private fun animateTo(target: Float, onEnd: (() -> Unit)? = null) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(thumbOffset, target).apply {
            duration = ANIMATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                thumbOffset = it.animatedValue as Float
                invalidate()
            }
            if (onEnd != null) doOnEnd { onEnd() }
            start()
        }
    }

    private companion object {
        const val DEFAULT_HEIGHT_DP = 64
        const val CONFIRM_THRESHOLD = 0.85f
        const val ANIMATION_MS = 180L
    }
}
