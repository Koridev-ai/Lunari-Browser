package com.lunari.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

@SuppressLint("ViewConstructor")
class FindBar(context: Context, private val onClose: () -> Unit) : LinearLayout(context) {

    private var target: WebView? = null

    val isOpen: Boolean
        get() = target != null

    private val input = EditText(context).apply {
        setSingleLine()
        hint = "Buscar en la página"
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#9A9AA0"))
        textSize = 16f
        background = null
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setPadding(dp(14), dp(10), dp(8), dp(10))
    }

    private val counter = TextView(context).apply {
        setTextColor(Color.parseColor("#9A9AA0"))
        textSize = 14f
        setPadding(dp(4), 0, dp(8), 0)
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
        visibility = View.GONE

        addView(input, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(counter, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addButton(MainMenu.Icon.UP, "Anterior") { target?.findNext(false) }
        addButton(MainMenu.Icon.DOWN, "Siguiente") { target?.findNext(true) }
        addButton(MainMenu.Icon.CLOSE, "Cerrar búsqueda") { close() }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable?) {
                search(s?.toString().orEmpty())
            }
        })
        input.setOnEditorActionListener { _, _, _ ->
            target?.findNext(true)
            keyboard().hideSoftInputFromWindow(input.windowToken, 0)
            true
        }
    }

    fun open(view: WebView) {
        close()
        target = view
        view.setFindListener { active, total, done ->
            if (done && input.text.isNotEmpty()) {
                counter.text = if (total == 0) "0/0" else "${active + 1}/$total"
            }
        }
        visibility = View.VISIBLE
        input.setText("")
        input.requestFocus()
        input.post { keyboard().showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
    }

    fun close() {
        val view = target ?: return
        target = null
        view.clearMatches()
        view.setFindListener(null)
        keyboard().hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        visibility = View.GONE
        onClose()
    }

    private fun search(query: String) {
        val view = target ?: return
        if (query.isEmpty()) {
            view.clearMatches()
            counter.text = ""
        } else {
            view.findAllAsync(query)
        }
    }

    private fun addButton(icon: MainMenu.Icon, label: String, onClick: () -> Unit) {
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        val button = ImageView(context).apply {
            setImageDrawable(MainMenu.LineIcon(icon))
            contentDescription = label
            setBackgroundResource(ripple.resourceId)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { onClick() }
        }
        addView(button, LayoutParams(dp(44), dp(44)))
    }

    private fun keyboard(): InputMethodManager =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
