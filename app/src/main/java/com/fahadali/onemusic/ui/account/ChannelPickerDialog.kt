package com.fahadali.onemusic.ui.account

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.YouTubeProfile
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import coil3.dispose
import kotlinx.coroutines.launch
import dev.oneuiproject.oneui.R as OuiR

/**
 * Settings > Accounts > YouTube Music > Channel: the identities the signed-in login can act as (its own channel and its brand
 * accounts), each with its picture, name and handle (or "Brand account"), the one in use checked; the last row opens YouTube Music
 * itself to manage them. Shows the stored list at once and asks YouTube for a fresh one in the background. Picking one closes the
 * picker; the switch runs on the app's scope and the Channel row shows its spinner.
 */
class ChannelPickerDialog : AppCompatDialogFragment() {

    private val adapter = ChannelAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accounts = requireContext().graph.accounts
        show(accounts.state.value)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { accounts.state.collect(::show) }
                launch { runCatching { accounts.loadChannels() } }
            }
        }
    }

    private fun show(state: AccountState) {
        val signedIn = state as? AccountState.SignedIn
        if (signedIn == null) {
            if (isAdded && state !is AccountState.Restoring) dismissAllowingStateLoss()
            return
        }
        adapter.submit(signedIn.profiles, signedIn.profile.profileId)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val graph = requireContext().graph
        return OneDialog(requireContext())
            .setTitle(R.string.account_channel)
            .setAdapter(adapter) { _, which ->
                val profile = adapter.profileAt(which)
                if (profile == null) {
                    (parentFragment as? YouTubeAccountFragment)?.manageChannels()
                } else if (profile.profileId != adapter.currentId) {
                    val accounts = graph.accounts
                    graph.appScope.launch { accounts.selectProfile(profile.profileId) }
                }
                dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    /** The channels, then "Manage channels on YouTube Music". Few rows (a login's channels): a plain list adapter with stable ids. */
    private class ChannelAdapter : BaseAdapter() {
        private var profiles: List<YouTubeProfile> = emptyList()
        var currentId: String? = null
            private set

        fun submit(profiles: List<YouTubeProfile>, currentId: String) {
            if (profiles == this.profiles && currentId == this.currentId) return
            this.profiles = profiles
            this.currentId = currentId
            notifyDataSetChanged()
        }

        fun profileAt(position: Int): YouTubeProfile? = profiles.getOrNull(position)

        override fun getCount() = profiles.size + 1

        override fun getItem(position: Int): Any? = profileAt(position)

        override fun getItemId(position: Int): Long = profileAt(position)?.profileId?.hashCode()?.toLong() ?: Long.MIN_VALUE

        override fun hasStableIds() = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)
            val avatar = row.findViewById<ImageView>(R.id.channel_avatar)
            val name = row.findViewById<TextView>(R.id.channel_name)
            val handle = row.findViewById<TextView>(R.id.channel_handle)
            val check = row.findViewById<RadioButton>(R.id.channel_check)
            val profile = profileAt(position)
            if (profile == null) {
                // A recycled channel row may still be loading its picture: cancelled, so it never lands over the globe.
                avatar.dispose()
                avatar.background = null
                avatar.clipToOutline = false
                avatar.setPadding(0, 0, 0, 0)
                avatar.scaleType = ImageView.ScaleType.CENTER
                avatar.setImageResource(OuiR.drawable.ic_oui_internet_website)
                avatar.imageTintList = android.content.res.ColorStateList.valueOf(ThemeColors.textPrimary(row.context))
                name.setText(R.string.account_manage_channels)
                name.maxLines = 2
                handle.visibility = View.GONE
                check.visibility = View.INVISIBLE
                row.contentDescription = null
                ViewCompat.setStateDescription(row, null)
                ViewCompat.setAccessibilityDelegate(row, null)
                return row
            }
            avatar.imageTintList = null
            AccountAvatar.show(avatar, profile.avatar)
            name.text = profile.name
            name.maxLines = 1
            val line = profile.handle.takeIf { it.isNotBlank() }
                ?: if (profile.isBrandAccount) row.context.getString(R.string.account_brand) else null
            handle.text = line
            handle.visibility = if (line == null) View.GONE else View.VISIBLE
            check.visibility = View.VISIBLE
            val checked = profile.profileId == currentId
            check.isChecked = checked
            // The radio button is left out for TalkBack (the row is the target): the row says which channel is in use.
            ViewCompat.setStateDescription(row, row.context.getString(if (checked) R.string.selected else R.string.not_selected))
            ViewCompat.setAccessibilityDelegate(row, if (checked) CHECKED else UNCHECKED)
            return row
        }
    }

    /** A channel row read as a radio button, checked or not. */
    private class RadioRow(private val checked: Boolean) : AccessibilityDelegateCompat() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = RadioButton::class.java.name
            info.isCheckable = true
            info.isChecked = checked
        }
    }

    companion object {
        const val TAG = "channel_picker"

        private val CHECKED: AccessibilityDelegateCompat = RadioRow(true)
        private val UNCHECKED: AccessibilityDelegateCompat = RadioRow(false)
    }
}
