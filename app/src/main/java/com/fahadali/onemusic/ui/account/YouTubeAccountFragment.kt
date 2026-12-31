package com.fahadali.onemusic.ui.account

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.Accounts
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.settings.SettingsPageFragment
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Settings > Accounts > YouTube Music.
 *
 * - Signed out: Sign in, and a line saying music plays without an account too.
 * - Signed in: the account (picture, name, email); Channel (the identity in use; a picker of the login's channels); Add another
 *   account; Switch account (with two or more); My account has Premium and Add plays to YouTube Music history; Sign out (red,
 *   confirmed).
 * - Expired (YouTube stopped accepting the session): the account, "Signed out by YouTube. Sign in again." and Sign in again.
 *
 * Rows that need YouTube are greyed out offline ("Needs an internet connection"), following the network as it changes. A switch shows
 * a spinner in its row and never blocks the page; it runs on the app's scope, so leaving the page does not cut it short.
 *
 * The rows are built once per kind of page (signed out, expired, signed in with one login or several); a change within the kind (a
 * channel list refreshed, the connection blinking) updates the rows in place, so the list keeps its place and the picture is not
 * loaded again. While the stored account is still being read the page says "Loading…".
 */
class YouTubeAccountFragment : SettingsPageFragment() {

    private val accounts: Accounts get() = requireContext().graph.accounts

    private var shownState: AccountState? = null
    private var shownOffline: Boolean? = null
    private var shownShape: String? = null
    private val busyRows = ArrayList<BusyRow>()
    private var confirm: AlertDialog? = null

    private val openSignIn = registerForActivityResult(SignInActivity.Open()) { result ->
        if (result == SignInActivity.RESULT_UNAVAILABLE) say(R.string.sign_in_unavailable)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = newScreen()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val graph = requireContext().graph
        val accounts = graph.accounts
        render(accounts.state.value, graph.runtime.network.value == NetworkState.OFFLINE)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(accounts.state, graph.runtime.network) { state, network -> state to (network == NetworkState.OFFLINE) }
                        .distinctUntilChanged()
                        .collect { (state, offline) -> render(state, offline) }
                }
                launch { accounts.busy.collect { busy -> busyRows.forEach { it.busy = busy } } }
            }
        }
    }

    override fun onDestroyView() {
        confirm?.dismiss()
        confirm = null
        super.onDestroyView()
    }

    /** Which rows the page has for [state]: the same shape is updated in place, another one is built afresh. */
    private fun shapeOf(state: AccountState): String = when (state) {
        AccountState.Restoring -> "restoring"
        AccountState.SignedOut -> "signed_out"
        is AccountState.Expired -> "expired"
        is AccountState.SignedIn -> if (state.accounts.size >= 2) "signed_in_several" else "signed_in"
    }

    /**
     * The page for [state]. The rows are built again only when the page's shape changes ([shapeOf]); otherwise their titles, lines and
     * enabled states are set in place (each one redrawn only if it changed). A switch's spinner is set on the rows in place.
     */
    private fun render(state: AccountState, offline: Boolean) {
        if (state == shownState && offline == shownOffline) return
        shownState = state
        shownOffline = offline
        val shape = shapeOf(state)
        if (shape != shownShape) {
            shownShape = shape
            build(state, offline)
        }
        update(state, offline)
    }

    /** The rows for [state]'s shape; [update] fills in what changes within it. */
    private fun build(state: AccountState, offline: Boolean) {
        busyRows.clear()
        val ctx = requireContext()
        val screen = newScreen()
        when (state) {
            AccountState.Restoring -> screen.addPreference(caption(getString(R.string.account_loading)).apply { key = "account_loading" })
            AccountState.SignedOut -> {
                val group = group(null).apply { key = "account_signed_out" }
                screen.addPreference(group)
                group.addPreference(
                    networkRow(ctx, "sign_in", getString(R.string.account_sign_in), getString(R.string.account_sign_in_summary), offline) {
                        openSignIn.launch(WebSessionMode.SIGN_IN)
                    },
                )
                screen.addPreference(caption(getString(R.string.account_signed_out_footer)).apply { key = "signed_out_footer" })
            }
            is AccountState.Expired -> {
                screen.addPreference(header(ctx, state.account.name, getString(R.string.account_expired), state.account.avatar))
                val group = group(null).apply { key = "account_expired" }
                screen.addPreference(group)
                group.addPreference(networkRow(ctx, "sign_in_again", getString(R.string.account_sign_in_again), null, offline) {
                    openSignIn.launch(WebSessionMode.SIGN_IN)
                })
                addSignOut(screen)
            }
            is AccountState.SignedIn -> {
                screen.addPreference(header(ctx, state.account.name, state.account.email, state.account.avatar))
                val account = group(getString(R.string.account_group_account)).apply { key = "account_rows" }
                screen.addPreference(account)
                account.addPreference(
                    networkRow(ctx, "channel", getString(R.string.account_channel), state.profile.name, offline, busyRow = true) {
                        ChannelPickerDialog().show(childFragmentManager, ChannelPickerDialog.TAG)
                    },
                )
                account.addPreference(networkRow(ctx, "add_account", getString(R.string.account_add), null, offline) {
                    openSignIn.launch(WebSessionMode.SIGN_IN)
                })
                if (state.accounts.size >= 2) {
                    val current = state.account.name.ifBlank { state.account.email }
                    account.addPreference(
                        networkRow(ctx, "switch_account", getString(R.string.account_switch), current, offline, busyRow = true) {
                            (shownState as? AccountState.SignedIn)?.let(::pickAccount)
                        },
                    )
                }
                val listening = group(getString(R.string.account_group_playback)).apply { key = "account_listening" }
                screen.addPreference(listening)
                listening.addPreference(switch(ctx, "premium", R.string.account_premium, R.string.account_premium_summary, Keys.PREMIUM_AUDIO))
                listening.addPreference(
                    switch(ctx, "send_plays", R.string.account_send_plays, R.string.account_send_plays_summary, Keys.SEND_PLAYS_TO_ACCOUNT),
                )
                addSignOut(screen)
            }
        }
        screen.addBottomInset()
        preferenceScreen = screen
        val busy = accounts.busy.value
        busyRows.forEach { it.busy = busy }
    }

    /** What changes within a shape: the account shown, the channel and login in use, and which rows the connection allows. */
    private fun update(state: AccountState, offline: Boolean) {
        when (state) {
            AccountState.Restoring -> Unit
            AccountState.SignedOut -> setNetworkRow("sign_in", getString(R.string.account_sign_in_summary), offline)
            is AccountState.Expired -> {
                setHeader(state.account.name, getString(R.string.account_expired), state.account.avatar)
                setNetworkRow("sign_in_again", null, offline)
            }
            is AccountState.SignedIn -> {
                setHeader(state.account.name, state.account.email, state.account.avatar)
                setNetworkRow("channel", state.profile.name, offline)
                setNetworkRow("add_account", null, offline)
                setNetworkRow("switch_account", state.account.name.ifBlank { state.account.email }, offline)
            }
        }
    }

    private fun setHeader(name: String, line: String, avatar: String?) {
        val header = findPreference<AccountHeaderPreference>("account_header") ?: return
        header.title = name
        header.summary = line
        header.avatar = avatar
    }

    private fun setNetworkRow(key: String, summary: String?, offline: Boolean) {
        val row = findPreference<Preference>(key) ?: return
        row.summary = if (offline) getString(R.string.account_needs_network) else summary
        row.isEnabled = !offline
    }

    private fun header(ctx: Context, name: String, line: String, avatar: String?) = AccountHeaderPreference(ctx, avatar).apply {
        key = "account_header"
        title = name
        summary = line
    }

    /** A row that needs YouTube: greyed out offline, with a line saying so in place of its own. */
    private fun networkRow(
        ctx: Context,
        key: String,
        title: String,
        summary: String?,
        offline: Boolean,
        busyRow: Boolean = false,
        open: () -> Unit,
    ): Preference {
        val row = if (busyRow) BusyRow(ctx).also { busyRows += it } else Preference(ctx)
        return row.apply {
            this.key = key
            this.title = title
            this.summary = if (offline) getString(R.string.account_needs_network) else summary
            isIconSpaceReserved = false
            isEnabled = !offline
            setOnPreferenceClickListener {
                if (!(this as? BusyRow)?.busy.orFalse()) open()
                true
            }
        }
    }

    private fun Boolean?.orFalse() = this == true

    private fun switch(ctx: Context, key: String, title: Int, summary: Int, setting: BooleanKey): SwitchPreferenceCompat {
        val settings = ctx.graph.settings
        return SwitchPreferenceCompat(ctx).apply {
            this.key = key
            setTitle(title)
            setSummary(summary)
            isIconSpaceReserved = false
            isPersistent = false
            // Attaching a row sets it from its default value (the framework's storage is NoStorage): the stored value is the default.
            setDefaultValue(settings[setting])
            isChecked = settings[setting]
            setOnPreferenceChangeListener { _, value ->
                settings[setting] = value as Boolean
                true
            }
        }
    }

    private fun addSignOut(screen: androidx.preference.PreferenceScreen) {
        val group = group(null).apply { key = "account_sign_out" }
        screen.addPreference(group)
        group.addPreference(
            DangerPreference(requireContext()).apply {
                key = "sign_out"
                setTitle(R.string.account_sign_out)
                isIconSpaceReserved = false
                setOnPreferenceClickListener { confirmSignOut(); true }
            },
        )
    }

    private fun confirmSignOut() {
        val accountCount = when (val state = shownState) {
            is AccountState.SignedIn -> state.accounts.size
            is AccountState.Expired -> state.accounts.size
            else -> 1
        }
        val name = (shownState as? AccountState.SignedIn)?.account?.name ?: (shownState as? AccountState.Expired)?.account?.name
        val message = if (accountCount >= 2 && !name.isNullOrBlank()) getString(R.string.account_sign_out_one, name)
        else getString(R.string.account_sign_out_last)
        val appScope = requireContext().graph.appScope
        val accounts = accounts
        confirm = OneDialog(requireContext())
            .setTitle(R.string.account_sign_out_title)
            .setMessage(message)
            .setPositiveButton(R.string.account_sign_out) { _, _ -> appScope.launch { accounts.signOut() } }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { confirm = null }
            .show()
    }

    /** Switch account: the logins kept, the active one checked. */
    private fun pickAccount(state: AccountState.SignedIn) {
        val others = state.accounts
        val names = others.map { if (it.email.isBlank()) it.name else "${it.name}\n${it.email}" }.toTypedArray()
        val checked = others.indexOfFirst { it.accountId == state.account.accountId }
        val appScope = requireContext().graph.appScope
        val accounts = accounts
        confirm = OneDialog(requireContext())
            .setTitle(R.string.account_switch)
            .setSingleChoiceItems(names, checked) { dialog, which ->
                dialog.dismiss()
                val target = others[which].accountId
                if (target != state.account.accountId) appScope.launch { accounts.switchAccount(target) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { confirm = null }
            .show()
    }

    /** "Manage channels on YouTube Music": YouTube Music itself, as the saved account, to choose a channel there. */
    internal fun manageChannels() = openSignIn.launch(WebSessionMode.SWITCH_CHANNEL)

    private fun say(text: Int) {
        val root = view ?: return
        root.snack(text, Snackbar.LENGTH_LONG)
    }

    /** The top of the page: the account's picture, name and email. Not a button, in the normal text colours. */
    private class AccountHeaderPreference(context: Context, avatar: String?) : Preference(context) {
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
            (holder.findViewById(R.id.account_header_avatar) as? ImageView)?.let { AccountAvatar.show(it, avatar) }
        }
    }

    /** A row that shows a spinner at its end while a switch runs. */
    private class BusyRow(context: Context) : Preference(context) {
        init {
            widgetLayoutResource = R.layout.pref_widget_busy
        }

        var busy = false
            set(value) {
                if (field == value) return
                field = value
                notifyChanged()
            }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            holder.findViewById(android.R.id.widget_frame)?.visibility = if (busy) View.VISIBLE else View.GONE
        }
    }

    /** Sign out: its title in One UI's red. */
    private class DangerPreference(context: Context) : Preference(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            (holder.findViewById(android.R.id.title) as? TextView)
                ?.setTextColor(context.getColor(dev.oneuiproject.oneui.design.R.color.oui_des_functional_red_color))
        }
    }
}
