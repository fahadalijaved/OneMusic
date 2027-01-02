package com.fahadali.onemusic.ui.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceViewHolder
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.party.PartyInvite
import com.fahadali.onemusic.engine.party.PartyMember
import com.fahadali.onemusic.engine.party.PartyProblem
import com.fahadali.onemusic.engine.party.PartySession
import com.fahadali.onemusic.engine.party.PartyState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import dev.oneuiproject.oneui.qr.QREncoder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Listen together (res/xml/prefs_listen_together.xml), from the main screen's and the player's menu and Settings: starts a session, or
 * joins one with the QR code or the code from another phone, or with a link ([EXTRA_INVITE]). In a session: the code to pass on, who is in
 * it, whether everyone chooses the music, and the way out.
 */
class ListenTogetherFragment : SettingsPageFragment(), SettingsActivity.Busy {

    private val graph get() = requireContext().graph
    private val party: PartySession get() = graph.party
    private val settings get() = graph.settings

    private lateinit var code: SessionCodePreference
    private lateinit var who: PreferenceGroup
    private lateinit var rule: Preference
    private lateinit var lock: TwoStatePreference
    private lateinit var start: Preference
    private lateinit var scan: Preference
    private lateinit var join: Preference
    private lateinit var name: Preference
    private lateinit var server: Preference
    private lateinit var caption: Preference
    private lateinit var leave: Preference
    private lateinit var aside: Preference
    private lateinit var back: Preference

    /** The groups of a page in a session, and of one in none. */
    private lateinit var inside: List<Preference>
    private lateinit var outside: List<Preference>

    /** The row that is getting this phone into a session, while it does. */
    private var connecting: Preference? = null

    override val isBusy: Boolean get() = connecting != null

    private val scanner = registerForActivityResult(ScanInviteActivity.Contract) { invite -> if (invite != null) named { joinInvited(invite, it) } }
    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scanner.launch(Unit) else view?.snack(getString(R.string.listen_together_scan_allow), Snackbar.LENGTH_LONG)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_listen_together)
        fun <T : Preference> row(key: String): T = requireNotNull(findPreference(key))
        code = row<SessionCodePreference>("code").apply {
            copy = ::copy
            share = ::share
        }
        aside = row("group_back")
        back = row("back")
        back.onTap { party.comeBack() }
        who = row<PreferenceCategory>("group_who")
        rule = row("rule")
        lock = row<TwoStatePreference>("lock").apply {
            setOnPreferenceChangeListener { _, on -> party.setLocked(on as Boolean) }
        }
        leave = row<Preference>("leave").onTap { party.leave() }
        start = row<Preference>("start").onTap { served { named { enter(start) { party.start(it) } } } }
        scan = row<Preference>("scan").onTap(::openScanner)
        join = row<Preference>("join").onTap { named(::askCode) }
        name = row<Preference>("name").onTap { askName() }
        server = row<Preference>("server").onTap { askServer() }
        caption = row("caption")
        inside = listOf(row("group_code"), who, row("group_host"))
        outside = listOf(row("group_enter"), row("group_you"), caption)
        show(party.state.value)
        preferenceScreen.addBottomInset()
    }

    private fun <T : Preference> T.onTap(run: () -> Unit): T = apply {
        setOnPreferenceClickListener { run(); true }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(party.state, settings.flow(Keys.PARTY_NAME), settings.flow(Keys.PARTY_SERVER)) { state, _, _ -> state }.collect(::show)
            }
        }
        arguments?.getString(EXTRA_INVITE)?.let(::askInvited)
    }

    override fun onStart() {
        super.onStart()
        party.nudge()
    }

    private fun show(state: PartyState) {
        val on = state.inParty
        for (group in inside) group.isVisible = on
        for (group in outside) group.isVisible = !on
        if (on) {
            showSession(state)
        } else {
            aside.isVisible = false
            rule.isVisible = false
            showNone()
        }
    }

    private fun showNone() {
        val known = party.available
        for (row in listOf(start, scan, join)) row.isEnabled = connecting == null
        start.summary = getString(
            when {
                connecting == start -> R.string.listen_together_connecting
                known -> R.string.listen_together_start_line
                else -> R.string.listen_together_start_first
            },
        )
        scan.summary = getString(if (connecting == scan) R.string.listen_together_joining else R.string.listen_together_scan_line)
        // In the accent once it is set, and not what the row is for.
        name.setSummaryUpdatable(settings[Keys.PARTY_NAME].isNotEmpty())
        server.setSummaryUpdatable(settings[Keys.PARTY_SERVER].isNotEmpty())
        name.summary = settings[Keys.PARTY_NAME].ifEmpty { getString(R.string.listen_together_name_none) }
        server.summary = settings[Keys.PARTY_SERVER].ifEmpty {
            getString(if (graph.ownPartyServer.isEmpty()) R.string.listen_together_server_none else R.string.listen_together_server_own)
        }
        caption.title = listOfNotNull(R.string.listen_together_about, R.string.listen_together_needs_server.takeIf { !known }).joinToString("\n\n", transform = ::getString)
    }

    private fun showSession(state: PartyState) {
        val me = state.me
        val session = state.code.orEmpty()
        code.show(session, PartyInvite(session, graph.partyServer).link, getString(if (state.connected) R.string.listen_together_code else R.string.listen_together_reconnecting))
        aside.isVisible = me?.away == true
        val alone = state.members.size <= 1
        back.setTitle(if (alone) R.string.listen_together_back_alone else R.string.listen_together_back)
        back.setSummary(if (alone) R.string.listen_together_back_alone_line else R.string.listen_together_back_line)
        lock.isVisible = state.isHost
        lock.isChecked = state.locked
        rule.isVisible = !state.isHost
        rule.title = if (state.controlsLocked) getString(R.string.listen_together_host_chooses, state.members.firstOrNull { it.host }?.name.orEmpty())
        else getString(R.string.listen_together_everyone_chooses)
        leave.summary = getString(R.string.listen_together_leave_line).takeIf { state.isHost && state.members.size > 1 }
        showWho(state)
    }

    /** A row for each person, in the order they came; rows stay where they are as others come and go. */
    private fun showWho(state: PartyState) {
        val gone = (0 until who.preferenceCount).map(who::getPreference).filter { row -> state.members.none { it.id == row.key } }
        gone.forEach(who::removePreference)
        state.members.forEachIndexed { index, member ->
            val row = who.findPreference<PersonRow>(member.id) ?: PersonRow(requireContext()).apply {
                key = member.id
                who.addPreference(this)
            }
            val mine = member.id == state.you
            row.order = index
            row.title = if (mine) getString(R.string.listen_together_you, member.name) else member.name
            row.summary = listOfNotNull(
                R.string.listen_together_host.takeIf { member.host },
                if (!member.connected) R.string.listen_together_offline else R.string.listen_together_away.takeIf { member.away },
            ).joinToString(" · ", transform = ::getString).ifEmpty { null }
            row.removes(if (state.isHost && !mine) getString(R.string.listen_together_remove_label, member.name) else null) { confirmRemove(member) }
        }
    }

    private fun confirmRemove(member: PartyMember) {
        OneDialog(requireContext())
            .removes(getString(R.string.listen_together_remove, member.name), getString(R.string.listen_together_remove_line))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.listen_together_remove_button) { _, _ -> party.remove(member) }
            .show()
    }

    // Into a session.

    /** Runs [then] once a server is set, which is asked for if there is none. */
    private fun served(then: () -> Unit) = if (party.available) then() else askServer(then)

    /** Runs [then] with the listener's name, which is asked for the first time. */
    private fun named(then: (String) -> Unit) {
        val name = settings[Keys.PARTY_NAME]
        if (name.isEmpty()) askName(then) else then(name)
    }

    /** [row] says that it is on its way. */
    private fun enter(row: Preference, work: suspend () -> PartyProblem?) {
        viewLifecycleOwner.lifecycleScope.launch {
            connecting = row
            show(party.state.value)
            val problem = try {
                work()
            } finally {
                connecting = null
                if (view != null) show(party.state.value)
            }
            problem?.let { view?.snack(getString(wordsOf(it))) }
            (activity as? SubPageActivity)?.reopenInOtherForm()
        }
    }

    private fun openScanner() {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanner.launch(Unit)
        else {
            (activity as? SubPageActivity)?.awaitAnswer()
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    private fun joinInvited(invite: PartyInvite, name: String) = enter(scan) { join(invite, name) }

    /** Into the session of [invite], on its server, which stays set: what was there before comes back only if that does not work. */
    private suspend fun join(invite: PartyInvite, name: String): PartyProblem? {
        val before = settings[Keys.PARTY_SERVER]
        settings[Keys.PARTY_SERVER] = invite.server.takeUnless { it.equals(graph.ownPartyServer, ignoreCase = true) }.orEmpty()
        return party.join(invite.code, name).also { problem -> if (problem != null) settings[Keys.PARTY_SERVER] = before }
    }

    /** An invitation from outside the app, which anyone may have sent: joined only once the listener has said so. */
    private fun askInvited(link: String) {
        // Kept until it is answered: folding the phone opens the page again.
        fun answered() {
            arguments?.remove(EXTRA_INVITE)
            activity?.intent?.removeExtra(EXTRA_INVITE)
        }
        val invite = PartyInvite.read(link)
        val now = party.state.value
        if (invite == null || now.code == invite.code) {
            answered()
            if (invite == null) view?.snack(R.string.listen_together_invite_wrong)
            return
        }
        val message = listOfNotNull(
            getString(R.string.listen_together_invited_leave).takeIf { now.inParty },
            getString(R.string.listen_together_invited_line, SessionCodePreference.spaced(invite.code), invite.server),
        ).joinToString("\n\n")
        OneDialog(requireContext()).setTitle(R.string.listen_together_invited).setMessage(message)
            .setNegativeButton(android.R.string.cancel) { _, _ -> answered() }
            .setPositiveButton(R.string.listen_together_join_button) { _, _ ->
                answered()
                named { joinInvited(invite, it) }
            }
            .setOnCancelListener { answered() }
            .show()
    }

    @StringRes
    private fun wordsOf(problem: PartyProblem): Int = when (problem) {
        PartyProblem.NO_SESSION, PartyProblem.REMOVED -> R.string.listen_together_no_session
        PartyProblem.FULL -> R.string.listen_together_full
        PartyProblem.BUSY -> R.string.listen_together_busy
        PartyProblem.VERSION -> R.string.listen_together_version
        PartyProblem.UNREACHABLE -> R.string.listen_together_unreachable
    }

    private fun askName(then: (String) -> Unit = {}) = ask(
        R.string.listen_together_name, R.string.listen_together_name_ask, R.string.listen_together_name_hint, R.string.listen_together_done,
        text = settings[Keys.PARTY_NAME], input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, most = MOST_NAME,
    ) { typed ->
        settings[Keys.PARTY_NAME] = typed
        then(typed)
        null
    }

    private fun askCode(name: String) = ask(
        R.string.listen_together_join, R.string.listen_together_join_ask, R.string.listen_together_code_hint, R.string.listen_together_join_button,
        input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
        working = R.string.listen_together_joining,
    ) { typed ->
        val invite = PartyInvite.read(typed)
        when {
            invite != null -> join(invite, name)?.let { getString(wordsOf(it)) }
            !party.available -> getString(R.string.listen_together_code_alone)
            else -> party.join(typed, name)?.let { getString(wordsOf(it)) }
        }
    }

    private fun askServer(then: () -> Unit = {}) = ask(
        R.string.listen_together_server, if (graph.ownPartyServer.isEmpty()) R.string.listen_together_server_ask else R.string.listen_together_server_ask_own,
        R.string.listen_together_server_hint, R.string.listen_together_done,
        text = settings[Keys.PARTY_SERVER], input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, canBeEmpty = true,
    ) { typed ->
        if (typed.isNotEmpty() && PartySession.address(typed) == null) {
            getString(R.string.listen_together_server_wrong)
        } else {
            settings[Keys.PARTY_SERVER] = typed
            if (typed.isNotEmpty()) then()
            null
        }
    }

    /**
     * Asks for one line. The dialog stays until [take] has taken it, its button saying [working] meanwhile: what [take] returns is why it
     * did not, said under the field.
     */
    private fun ask(
        @StringRes title: Int,
        @StringRes message: Int,
        @StringRes hint: Int,
        @StringRes confirm: Int,
        input: Int,
        text: String = "",
        most: Int = MOST_LINE,
        canBeEmpty: Boolean = false,
        @StringRes working: Int = confirm,
        take: suspend (String) -> String?,
    ) {
        val context = requireContext()
        // The message above brings its own room.
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_name, null).apply {
            updatePaddingRelative(resources.getDimensionPixelSize(R.dimen.listen_together_field_start), 0, resources.getDimensionPixelSize(R.dimen.listen_together_field_end))
        }
        val box = content.findViewById<TextInputLayout>(R.id.name_box)
        val field = content.findViewById<EditText>(R.id.name_field).apply {
            setHint(hint)
            inputType = input
            filters = arrayOf(InputFilter.LengthFilter(most))
            setText(text)
        }
        val dialog = OneDialog(context).setTitle(title).setMessage(message).setView(content)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(confirm, null).show()
        dialog.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        val ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        fun look() {
            ok.isEnabled = canBeEmpty || field.text.isNotBlank()
        }
        look()
        field.doAfterTextChanged {
            box.isErrorEnabled = false
            look()
        }
        field.setOnEditorActionListener { _, action, _ -> action == EditorInfo.IME_ACTION_DONE && ok.isEnabled && ok.performClick() }
        ok.setOnClickListener {
            ok.isEnabled = false
            ok.setText(working)
            viewLifecycleOwner.lifecycleScope.launch {
                val wrong = take(field.text.toString().trim())
                ok.setText(confirm)
                if (wrong == null) {
                    dialog.dismiss()
                } else {
                    box.error = wrong
                    look()
                }
            }
        }
        field.requestFocus()
    }

    // The invitation, passed on.

    private val link: String? get() = party.state.value.code?.let { PartyInvite(it, graph.partyServer).link }

    private fun copy() {
        val link = link ?: return
        requireContext().getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.listen_together_title), link))
        // Newer Android says so itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) view?.snack(R.string.listen_together_copied)
    }

    private fun share() {
        val link = link ?: return
        val text = getString(R.string.listen_together_invite, link)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    companion object {
        /** A [PartyInvite.link] to ask about as the page opens. */
        const val EXTRA_INVITE = "com.fahadali.onemusic.extra.INVITE"

        private const val MOST_NAME = 24
        private const val MOST_LINE = 200
    }
}

/** Someone in the session, with a button at the end that takes them out of it, for the host. */
private class PersonRow(context: Context) : Preference(context) {
    private var label: String? = null
    private var remove: () -> Unit = {}

    init {
        widgetLayoutResource = R.layout.pref_widget_remove
        isSelectable = false
        isPersistent = false
    }

    /** [label] says what the button does; without one there is none. */
    fun removes(label: String?, remove: () -> Unit) {
        this.remove = remove
        if (label == this.label) return
        this.label = label
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.titleInTextColour(context)
        holder.findViewById(android.R.id.widget_frame)?.isVisible = label != null
        holder.findViewById(R.id.person_remove)?.apply {
            contentDescription = label
            setOnClickListener { remove() }
        }
    }
}

/** The library writes the title of a row that takes no tap in the colour of its summary. */
private fun PreferenceViewHolder.titleInTextColour(context: Context) {
    (findViewById(android.R.id.title) as? TextView)?.setTextColor(ThemeColors.textPrimary(context))
}

/** The session's code, large and as the QR code of its invitation, with Copy and Share. */
class SessionCodePreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : Preference(context, attrs) {
    var copy: () -> Unit = {}
    var share: () -> Unit = {}
    private var code = ""
    private var link: String? = null
    private var qr: Bitmap? = null

    init {
        layoutResource = R.layout.pref_session_code
        isSelectable = false
    }

    /** [line]: what stands over the code. */
    fun show(code: String, link: String?, line: String) {
        this.code = code
        if (link != this.link) {
            this.link = link
            qr = link?.let { qrOf(context, it) }
            notifyChanged()
        }
        title = spaced(code)
        summary = line
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.titleInTextColour(context)
        // Read out letter by letter.
        holder.findViewById(android.R.id.title)?.contentDescription = code.toList().joinToString(" ")
        (holder.findViewById(R.id.session_qr) as? ImageView)?.apply {
            setImageBitmap(qr)
            isVisible = qr != null
        }
        holder.findViewById(R.id.session_qr_line)?.isVisible = qr != null
        holder.findViewById(R.id.session_copy)?.setOnClickListener { copy() }
        holder.findViewById(R.id.session_share)?.setOnClickListener { share() }
    }

    companion object {
        /** Two halves, as it is read out. */
        fun spaced(code: String): String = code.chunked((code.length + 1) / 2).joinToString(" ")

        /** Black on white in dark mode too, as large as it is shown. */
        internal fun qrOf(context: Context, text: String): Bitmap? = with(context.resources) {
            QREncoder(context, text).setSize(getDimensionPixelSize(R.dimen.listen_together_qr) - 2 * getDimensionPixelSize(R.dimen.listen_together_qr_room))
                .setBackgroundColor(Color.WHITE).setForegroundColor(Color.BLACK, true, true).setBorderWidth(0).roundedFrame(false).generate()
        }
    }
}
