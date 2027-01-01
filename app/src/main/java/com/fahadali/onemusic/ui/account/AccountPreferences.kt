package com.fahadali.onemusic.ui.account

import android.content.Context
import android.widget.ImageView
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors

/** The top of the page: the account's picture, name and email. Not a button, in the normal text colours. */
internal class AccountHeaderPreference(context: Context, avatar: String? = null, private val logo: android.graphics.drawable.Drawable? = null) : Preference(context) {
    /** The picture's address; set to another one, the row is drawn again (the same one: nothing happens). */
    var avatar: String? = avatar
        set(value) {
            if (field == value) return
            field = value
            notifyChanged()
        }

    init {
        layoutResource = R.layout.pref_account_header
        isSelectable = false
        isIconSpaceReserved = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.isClickable = false
        (holder.findViewById(android.R.id.title) as? TextView)?.setTextColor(ThemeColors.textPrimary(context))
        (holder.findViewById(android.R.id.summary) as? TextView)?.setTextColor(ThemeColors.textSecondary(context))
        (holder.findViewById(R.id.account_header_avatar) as? ImageView)?.let { image ->
            if (logo != null) image.setImageDrawable(logo) else AccountAvatar.show(image, avatar)
        }
    }
}

/** Destructive action with its title in One UI's red. */
internal class DangerPreference(context: Context) : Preference(context) {
    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        (holder.findViewById(android.R.id.title) as? TextView)
            ?.setTextColor(context.getColor(dev.oneuiproject.oneui.design.R.color.oui_des_functional_red_color))
    }
}
