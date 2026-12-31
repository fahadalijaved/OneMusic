package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.util.AttributeSet
import android.widget.RadioButton
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.widget.SeslSeekBar
import androidx.core.view.ViewCompat
import androidx.core.view.updatePadding
import androidx.preference.DropDownPreference
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceViewHolder
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.oneui95.RadioRow
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable

/**
 * One of a few choices that stand in the page itself, as One UI 9.5 has them where each needs a word of its own: a radio button, the
 * choice and a line under it. [RadioChoice] keeps the rows of one choice together.
 */
open class RadioRowPreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : TwoStatePreference(context, attrs) {
    init {
        layoutResource = R.layout.pref_radio_row
        isIconSpaceReserved = false
    }

    /** A tap chooses it; only another choice lets go of it. */
    override fun onClick() {
        if (!isChecked && callChangeListener(true)) isChecked = true
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val res = context.resources
        val space = res.getDimensionPixelSize(if (summary.isNullOrEmpty()) R.dimen.radio_row_space else R.dimen.radio_row_space_two_lines)
        holder.itemView.updatePadding(top = space, bottom = space)
        val button = holder.findViewById(R.id.radio) as RadioButton
        button.isChecked = isChecked
        RadioRow.of(holder.itemView, button)
        holder.seslSetDividerStartOffset(res.getDimensionPixelSize(R.dimen.radio_rule_offset))
    }
}

/** A choice whose rows ([RadioRowPreference]) stand in [group], one for each of [values]; [pick] hears the one tapped. */
class RadioChoice(private val group: PreferenceGroup, private val values: List<String>, private val pick: (String) -> Unit) {

    private val rows = values.map { value ->
        RadioRowPreference(group.context).apply {
            key = "${group.key}_$value"
            isPersistent = false
            setOnPreferenceChangeListener { _, _ -> pick(value); true }
            group.addPreference(this)
        }
    }

    /** The rows' words: a name, and a line under it where there is something to say. */
    fun say(@StringRes name: (String) -> Int, line: (String) -> Int? = { null }) = rows.forEachIndexed { i, row ->
        row.title = group.context.getString(name(values[i]))
        row.summary = line(values[i])?.let(group.context::getString)
    }

    fun mark(value: String) = rows.forEachIndexed { i, row -> row.isChecked = values[i] == value }
}

/**
 * A row with a few short choices: it shows the one that is on, and a tap opens them all as a popup menu by it, as One UI 9.5's settings do
 * where the choices need no explaining.
 */
class ChoicePreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : DropDownPreference(context, attrs) {
    init {
        setSummaryUpdatable(true)
    }

    fun offer(values: List<String>, names: List<CharSequence>, now: String, pick: (String) -> Unit) {
        entries = names.toTypedArray()
        entryValues = values.toTypedArray()
        show(now)
        setOnPreferenceChangeListener { _, value -> pick(value as String); true }
    }

    /** [value] is the one that is on; the row says its name, or [line] where that says more. */
    fun show(value: String, line: CharSequence? = null) {
        if (this.value != value) this.value = value
        val said = line ?: entry
        if (summary != said) summary = said
    }
}

/**
 * A slider in a row of its own, as One UI 9.5's music settings have it: the title, the value in the accent colour in the middle, and the
 * thick slider under them. The row itself takes no tap.
 */
class SliderRowPreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : Preference(context, attrs) {

    private var steps = 0
    private var step = 0
    private var says: (Int) -> CharSequence = { it.toString() }
    private var moved: (Int) -> Unit = {}
    private var slider: SeslSeekBar? = null
    private var line: TextView? = null
    private var said: CharSequence? = null

    init {
        layoutResource = R.layout.pref_slider_row
        isSelectable = false
        isIconSpaceReserved = false
    }

    /** From 0 to [steps]; [says] is the value at a step in words, [moved] hears the finger move it. */
    fun slide(steps: Int, says: (Int) -> CharSequence, moved: (Int) -> Unit) {
        this.steps = steps
        this.says = says
        this.moved = moved
    }

    /** Where the slider stands; [line] says the value where it lies between two steps. */
    fun show(step: Int, line: CharSequence? = null) {
        this.step = step.coerceIn(0, steps)
        said = line
        write()
    }

    private fun write() {
        val words = said ?: says(step)
        line?.text = words
        val slider = slider ?: return
        ViewCompat.setStateDescription(slider, words)
        if (slider.progress != step) slider.progress = step
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        // The library takes a row that can't be tapped for a caption, in the accent colour.
        (holder.findViewById(android.R.id.title) as TextView).setTextColor(ThemeColors.textPrimary(context))
        line = holder.findViewById(R.id.slider_value) as TextView
        val bar = holder.findViewById(R.id.slider) as SeslSeekBar
        bar.setOnSeekBarChangeListener(null)
        bar.max = steps
        bar.contentDescription = title
        slider = bar
        write()
        bar.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                show(progress)
                moved(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeslSeekBar) = Unit
        })
    }
}
