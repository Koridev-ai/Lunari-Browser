package com.lunari.browser

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object TabSwitcher {

    class Card(
        val title: String,
        val icon: Bitmap?,
        val preview: Bitmap?,
        val home: Boolean,
        val current: Boolean,
        val select: () -> Unit,
        val close: () -> Unit
    )

    private val backdrop = Color.parseColor("#1B1B1F")
    private val surface = Color.parseColor("#3C3C42")
    private val page = Color.parseColor("#232328")

    fun show(activity: Activity, accent: Int, cards: () -> List<Card>, onNew: () -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        val screen = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backdrop)
        }

        val header = FrameLayout(activity).apply { setPadding(dp(16), dp(12), dp(16), dp(12)) }
        val add = TextView(activity).apply {
            text = "+"
            textSize = 30f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(Color.WHITE)
            contentDescription = "Nueva pestaña"
            this.background = rounded(accent, 14)
            setOnClickListener {
                dialog.dismiss()
                onNew()
            }
        }
        val count = TextView(activity).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            this.background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.WHITE)
                cornerRadius = dp(7).toFloat()
            }
        }
        header.addView(add, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL))
        header.addView(count, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        screen.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(16))
        }
        val scroll = ScrollView(activity).apply { addView(grid) }
        screen.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val cardWidth = (activity.resources.displayMetrics.widthPixels - dp(20)) / 2 - dp(12)
        val previewHeight = (cardWidth * 1.25f).toInt()

        fun cardView(card: Card): View {
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(5), 0, dp(5), dp(5))
                this.background = rounded(if (card.current) accent else surface, 20)
                setOnClickListener {
                    dialog.dismiss()
                    card.select()
                }
            }
            val bar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), 0, 0, 0)
            }
            val icon = ImageView(activity).apply {
                if (card.icon != null) {
                    setImageBitmap(card.icon)
                } else {
                    setImageDrawable(MainMenu.LineIcon(if (card.home) MainMenu.Icon.HOME else MainMenu.Icon.TABS))
                }
            }
            bar.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)))
            bar.addView(
                TextView(activity).apply {
                    text = card.title
                    textSize = 14f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(Color.WHITE)
                    setPadding(dp(8), 0, 0, 0)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val close = ImageView(activity).apply {
                setImageDrawable(MainMenu.LineIcon(MainMenu.Icon.CLOSE))
                contentDescription = "Cerrar ${card.title}"
                setPadding(dp(11), dp(11), dp(11), dp(11))
            }
            bar.addView(close, LinearLayout.LayoutParams(dp(40), dp(44)))
            box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))

            val preview = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                this.background = rounded(page, 16)
                clipToOutline = true
                if (card.preview != null) setImageBitmap(card.preview)
            }
            box.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, previewHeight))
            close.setOnClickListener { card.close() }
            return box
        }

        fun render() {
            grid.removeAllViews()
            val items = cards()
            count.text = items.size.toString()
            items.chunked(2).forEach { pair ->
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                for (slot in 0..1) {
                    val card = pair.getOrNull(slot)
                    val view = if (card == null) {
                        View(activity)
                    } else {
                        cardView(
                            Card(card.title, card.icon, card.preview, card.home, card.current, card.select) {
                                card.close()
                                render()
                            }
                        )
                    }
                    row.addView(
                        view,
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins(dp(6), dp(6), dp(6), dp(6))
                        }
                    )
                }
                grid.addView(row)
            }
        }

        render()
        dialog.setContentView(screen)
        dialog.window?.apply {
            statusBarColor = backdrop
            navigationBarColor = backdrop
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        dialog.show()
    }
}
