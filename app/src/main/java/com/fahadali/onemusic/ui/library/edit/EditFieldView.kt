package com.fahadali.onemusic.ui.library.edit

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.R as OuiR

/**
 * A field of Edit song info as One UI 9.5's music app has it: what it is in small accent-coloured letters, the text on a line of its own,
 * and a minus at the end that empties it. With nothing in it the name stands in the field as its grey hint, and the button is a plus that
 * opens it.
 */
class EditFieldView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    val field: EditText
    private val label: TextView
    private val button: ImageButton

    /** The plus opened the field. */
    var onOpened: () -> Unit = {}

    /** What an open field with nothing in it says (an untitled song's file name). */
    private var openHint: CharSequence? = null

    private var open = true

    init {
        orientation = HORIZONTAL
        gravity = Gravity.BOTTOM
        setPaddingRelative(resources.getDimensionPixelSize(R.dimen.space_xl), 0, resources.getDimensionPixelSize(R.dimen.space_m), 0)
        LayoutInflater.from(context).inflate(R.layout.view_edit_field, this, true)
        label = findViewById(R.id.edit_label)
        field = findViewById(R.id.edit_field)
        button = findViewById(R.id.edit_field_button)
        button.background = ThemeColors.roundedRipple(context, BUTTON_RADIUS_DP)
        button.setOnClickListener { toggle() }
        field.doAfterTextChanged { if (!it.isNullOrEmpty()) open(true) }
    }

    /** What the field is for. [id] is the text field's own, so that what is typed is kept under it when the page is made again. */
    fun bind(@StringRes name: Int, id: Int, input: Int, action: Int, openHint: CharSequence? = null) {
        this.openHint = openHint
        field.id = id
        field.inputType = input
        field.imeOptions = action
        label.setText(name)
        label.labelFor = id
        open(false)
    }

    private fun toggle() {
        if (open) {
            field.text = null
            open(false)
        } else {
            open(true)
            onOpened()
        }
    }

    private fun open(on: Boolean) {
        if (on == open) return
        open = on
        label.isVisible = on
        field.hint = if (on) openHint else label.text
        button.setImageResource(if (on) OuiR.drawable.ic_oui_minus else OuiR.drawable.ic_oui_add)
        button.contentDescription = context.getString(if (on) R.string.edit_song_field_clear else R.string.edit_song_field_add, label.text)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        for (part in listOf(label, field, button)) part.isEnabled = enabled
    }

    private companion object {
        const val BUTTON_RADIUS_DP = 24f
    }
}
