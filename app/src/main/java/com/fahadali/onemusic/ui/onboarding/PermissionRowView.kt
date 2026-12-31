package com.fahadali.onemusic.ui.onboarding

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.permissions.Access
import dev.oneuiproject.oneui.ktx.userUpdatableSummaryColor

/**
 * One permission on the first run's permissions page: its icon, its name as Android's permission page calls
 * it, what OneMusic uses it for, and its state. Granted: "Allowed" under the text in the summary colour of a value. Otherwise an end
 * button when there is something to tap ("Allow", or "Open settings" once Android no longer shows its prompt); the music row has
 * none while it is still asked for by Continue.
 *
 * TalkBack reads the text part as one item (name, use, state); the button is a separate item.
 */
class PermissionRowView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private val icon: ImageView
    private val title: TextView
    private val summary: TextView
    private val status: TextView
    private val action: Button

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        updatePadding(top = resources.getDimensionPixelSize(R.dimen.permission_row_top), bottom = resources.getDimensionPixelSize(R.dimen.permission_row_bottom))
        LayoutInflater.from(context).inflate(R.layout.view_permission_row, this, true)
        icon = findViewById(R.id.permission_icon)
        title = findViewById(R.id.permission_title)
        summary = findViewById(R.id.permission_summary)
        status = findViewById(R.id.permission_status)
        action = findViewById(R.id.permission_action)
        status.setTextColor(context.userUpdatableSummaryColor)
        ViewCompat.setScreenReaderFocusable(findViewById(R.id.permission_text), true)
    }

    fun bind(@DrawableRes iconRes: Int, name: CharSequence, use: CharSequence) {
        icon.setImageResource(iconRes)
        title.text = name
        summary.text = use
    }

    /**
     * Shows [access]: "Allowed", or a button that runs [onAction]. [askWithButton] false (the music row, asked by Continue): no
     * button while Android's prompt can still be shown.
     */
    fun show(access: Access, askWithButton: Boolean, onAction: (Access) -> Unit) {
        status.isVisible = access == Access.ALLOWED
        val label = when (access) {
            Access.ALLOWED -> 0
            Access.ASK -> if (askWithButton) R.string.action_allow else 0
            Access.OPEN_SETTINGS -> R.string.action_open_settings
        }
        action.isVisible = label != 0
        if (label != 0) {
            action.setText(label)
            action.contentDescription = context.getString(R.string.permission_action_description, action.text, title.text)
            action.setOnClickListener { onAction(access) }
        } else {
            action.setOnClickListener(null)
        }
    }
}
