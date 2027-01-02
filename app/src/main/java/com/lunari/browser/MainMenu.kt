package com.lunari.browser

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView

object MainMenu {

    enum class Icon { NEW_TAB, TABS, HOME, STAR, SHIELD, BLOCK, SKIP, MOON, PALETTE, CHECKED, UNCHECKED, SEARCH, UP, DOWN, CLOSE, DOWNLOAD }

    class Item(
        val icon: Icon,
        val label: String,
        val checked: Boolean? = null,
        val action: () -> Unit
    )

    private val surface = Color.parseColor("#46464A")
    private val content = Color.parseColor("#E3E3E6")
    private val divider = Color.parseColor("#59595E")

    fun show(activity: Activity, anchor: View, groups: List<List<Item>>) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val ripple = TypedValue()
        activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)

        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            background = GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(24).toFloat()
            }
            clipToOutline = true
            addView(list)
        }
        val width = minOf(dp(300), anchor.width - dp(24))
        val popup = PopupWindow(scroll, width, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = dp(8).toFloat()
            animationStyle = android.R.style.Animation_Dialog
        }

        groups.forEachIndexed { index, group ->
            if (index > 0) {
                val line = View(activity).apply { setBackgroundColor(divider) }
                list.addView(
                    line,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        setMargins(dp(20), dp(6), dp(20), dp(6))
                    }
                )
            }
            group.forEach { item ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(20), 0, dp(20), 0)
                    setBackgroundResource(ripple.resourceId)
                    setOnClickListener {
                        popup.dismiss()
                        item.action()
                    }
                }
                row.addView(
                    ImageView(activity).apply { setImageDrawable(LineIcon(item.icon)) },
                    LinearLayout.LayoutParams(dp(24), dp(24))
                )
                row.addView(
                    TextView(activity).apply {
                        text = item.label
                        textSize = 16f
                        maxLines = 1
                        setTextColor(content)
                        setPadding(dp(18), 0, dp(12), 0)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
                val checked = item.checked
                if (checked != null) {
                    row.contentDescription = item.label + if (checked) ", activado" else ", desactivado"
                    row.addView(
                        ImageView(activity).apply {
                            setImageDrawable(LineIcon(if (checked) Icon.CHECKED else Icon.UNCHECKED))
                        },
                        LinearLayout.LayoutParams(dp(22), dp(22))
                    )
                }
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
            }
        }

        list.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        popup.height = minOf(list.measuredHeight, anchor.height - dp(24))
        popup.showAtLocation(anchor, Gravity.BOTTOM or Gravity.END, dp(8), dp(8))
    }

    class LineIcon(private val icon: Icon) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = content
            style = Paint.Style.STROKE
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
            val path = Path()
            when (icon) {
                Icon.NEW_TAB -> {
                    path.addRoundRect(RectF(4f, 4f, 20f, 20f), 3f, 3f, Path.Direction.CW)
                    path.line(12f, 8f, 12f, 16f)
                    path.line(8f, 12f, 16f, 12f)
                }
                Icon.TABS -> {
                    path.addRoundRect(RectF(8f, 8f, 20f, 20f), 2f, 2f, Path.Direction.CW)
                    path.shape(false, 4f, 16f, 4f, 4f, 16f, 4f)
                }
                Icon.HOME -> {
                    path.shape(false, 3f, 11f, 12f, 4f, 21f, 11f)
                    path.shape(false, 6f, 10f, 6f, 20f, 18f, 20f, 18f, 10f)
                }
                Icon.STAR -> path.shape(
                    true,
                    12f, 3f, 14.6f, 9f, 21f, 9.6f, 16.2f, 13.9f, 17.6f, 20.2f,
                    12f, 16.9f, 6.4f, 20.2f, 7.8f, 13.9f, 3f, 9.6f, 9.4f, 9f
                )
                Icon.SHIELD -> {
                    path.shape(true, 12f, 3f, 19f, 6f, 18f, 15f, 12f, 21f, 6f, 15f, 5f, 6f)
                    path.shape(false, 9f, 11.5f, 11f, 13.5f, 15f, 9.5f)
                }
                Icon.BLOCK -> {
                    path.addCircle(12f, 12f, 8.5f, Path.Direction.CW)
                    path.line(6f, 6f, 18f, 18f)
                }
                Icon.SKIP -> {
                    path.shape(true, 4f, 6f, 12f, 12f, 4f, 18f)
                    path.shape(true, 12f, 6f, 20f, 12f, 12f, 18f)
                }
                Icon.MOON -> {
                    path.moveTo(20f, 14.5f)
                    path.cubicTo(13f, 17f, 7f, 11f, 9.5f, 4f)
                    path.cubicTo(1f, 7f, 3f, 20f, 12f, 20f)
                    path.cubicTo(16f, 20f, 19f, 17.5f, 20f, 14.5f)
                    path.close()
                }
                Icon.PALETTE -> {
                    path.addCircle(12f, 12f, 9f, Path.Direction.CW)
                    path.addCircle(8f, 10f, 0.6f, Path.Direction.CW)
                    path.addCircle(12f, 7.5f, 0.6f, Path.Direction.CW)
                    path.addCircle(16f, 10f, 0.6f, Path.Direction.CW)
                }
                Icon.CHECKED -> {
                    path.addRoundRect(RectF(3f, 3f, 21f, 21f), 3f, 3f, Path.Direction.CW)
                    path.shape(false, 7.5f, 12.5f, 10.5f, 15.5f, 16.5f, 9f)
                }
                Icon.UNCHECKED -> path.addRoundRect(RectF(3f, 3f, 21f, 21f), 3f, 3f, Path.Direction.CW)
                Icon.SEARCH -> {
                    path.addCircle(10.5f, 10.5f, 6.5f, Path.Direction.CW)
                    path.line(15.5f, 15.5f, 21f, 21f)
                }
                Icon.UP -> path.shape(false, 6f, 15f, 12f, 9f, 18f, 15f)
                Icon.DOWN -> path.shape(false, 6f, 9f, 12f, 15f, 18f, 9f)
                Icon.DOWNLOAD -> {
                    path.line(12f, 4f, 12f, 15f)
                    path.shape(false, 7f, 10f, 12f, 15f, 17f, 10f)
                    path.line(5f, 20f, 19f, 20f)
                }
                Icon.CLOSE -> {
                    path.line(6f, 6f, 18f, 18f)
                    path.line(18f, 6f, 6f, 18f)
                }
            }
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        private fun Path.line(x1: Float, y1: Float, x2: Float, y2: Float) {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }

        private fun Path.shape(closed: Boolean, vararg points: Float) {
            moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
            if (closed) close()
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
