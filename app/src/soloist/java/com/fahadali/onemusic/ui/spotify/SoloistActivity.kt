package com.fahadali.onemusic.ui.spotify

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.launch

class SoloistActivity : SubPageActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<ToolbarLayout>(R.id.settings_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            setTitle(getString(R.string.soloist_title))
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
            if (opensWindow) showNavigationButtonAsBack = false
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.settings_page, SoloistSettingsFragment()).commit()
        }
    }
}

class SoloistSettingsFragment : SpotifyPreferencePage() {
    private var dialog: AlertDialog? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                SoloistSetup.state.collect(::render)
            }
        }
    }

    private fun render(state: SoloistSetup.State) {
        val screen = newScreen()
        val player = state.player
        val installed = SoloistSetup.installed(requireContext()) && state.message != R.string.soloist_update_required
        val configured = SoloistSetup.configured(requireContext())
        val title = when {
            !state.running && installed && configured -> R.string.soloist_ready
            !state.running && installed -> R.string.soloist_add_key
            !state.running -> R.string.soloist_about
            player == null -> R.string.soloist_starting
            player.active -> R.string.soloist_connected
            state.discovery.failed -> R.string.soloist_discovery_failed
            state.discovery.name == null -> R.string.soloist_discovering
            else -> R.string.soloist_available
        }
        val line = when {
            state.message != 0 -> getString(state.message)
            !state.running && installed && configured -> getString(R.string.soloist_pair)
            !state.running && installed -> getString(R.string.soloist_downloaded)
            !state.running -> getString(R.string.soloist_explain)
            player?.active == true -> if (player.title.isBlank()) null else getString(
                if (player.playing) R.string.spotify_connect_playing else R.string.spotify_connect_paused, player.title)
            state.discovery.failed -> getString(R.string.soloist_discovery_help)
            state.discovery.name != null -> getString(R.string.soloist_select, state.discovery.name)
            else -> getString(R.string.soloist_wait)
        }
        val heading = if (title == R.string.soloist_available) getString(title, state.discovery.name) else getString(title)
        screen.header(heading, line.orEmpty())
        if (state.running) {
            if (player?.active == true) {
                screen.section(getString(R.string.account_group_playback)) {
                    row("play", getString(if (player.playing) R.string.soloist_pause else R.string.soloist_play)) {
                        send(if (player.playing) SoloistService.PAUSE else SoloistService.PLAY)
                    }
                    row("previous", getString(R.string.soloist_previous)) { send(SoloistService.PREVIOUS) }
                    row("next", getString(R.string.soloist_next)) { send(SoloistService.NEXT) }
                }
            } else if (player != null && (state.discovery.name != null || player.paired)) {
                screen.section {
                    row("open", getString(R.string.soloist_open)) { open("https://open.spotify.com/", "com.spotify.music") }
                }
            }
            screen.section {
                row("stop", getString(R.string.soloist_stop)) { send(SoloistService.STOP) }
            }
        } else if (!state.busy) {
            if (installed && configured) {
                screen.section {
                    row("start", getString(R.string.soloist_start)) {
                        if (SoloistSetup.reserve(SoloistSetup.State(running = true))) send(SoloistService.START)
                    }
                }
            }
            if (!installed) {
                screen.section(getString(R.string.soloist_setup)) {
                    row("download", getString(R.string.soloist_download), getString(R.string.soloist_source)) {
                        SoloistSetup.download(requireContext())
                    }
                }
            } else {
                screen.section(getString(R.string.soloist_key_group)) {
                    if (!configured) row("dashboard", getString(R.string.soloist_get_key), getString(R.string.soloist_dashboard)) {
                        open("https://developer.spotify.com/dashboard/soloist")
                    }
                    row("key", getString(if (configured) R.string.soloist_change else R.string.soloist_enter)) { key(configured) }
                }
                screen.addPreference(caption(getString(R.string.soloist_privacy)))
            }
            screen.section(getString(R.string.soloist_about_group)) {
                row("credit", getString(R.string.soloist_credit), getString(R.string.soloist_credit_detail)) {
                    open("https://github.com/Lelonio/Square/tree/d4a624329d7c83d0f444a03d1c2f678595d9e5d8/soloist")
                }
            }
            screen.addPreference(caption(getString(R.string.soloist_info) + " " + getString(R.string.soloist_matching)))
            if (configured) screen.section {
                row("forget", getString(R.string.soloist_forget), danger = true) {
                    dialog = OneDialog(requireContext()).setTitle(R.string.soloist_forget)
                        .setMessage(R.string.soloist_confirm).setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.soloist_forget_action) { _, _ -> SoloistSetup.forget(requireContext()) }.show()
                }
            }
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }

    private fun send(action: String) {
        val intent = Intent(requireContext(), SoloistService::class.java).setAction(action)
        try {
            if (action == SoloistService.START) requireContext().startForegroundService(intent) else requireContext().startService(intent)
        } catch (_: IllegalStateException) {
            if (action == SoloistService.START) SoloistSetup.state.value = SoloistSetup.State(message = R.string.soloist_start_error)
        }
    }

    private fun open(url: String, preferred: String? = null) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        if (preferred != null && runCatching { startActivity(intent.setPackage(preferred)) }.isSuccess) return
        runCatching { startActivity(intent.setPackage(null)) }.onFailure { requireView().snack(R.string.soloist_no_browser) }
    }

    private fun key(replace: Boolean) {
        val view = layoutInflater.inflate(R.layout.dialog_name, null)
        val field = view.findViewById<EditText>(R.id.name_field).apply {
            setHint(R.string.soloist_key)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSaveEnabled = false
            filters = arrayOf(InputFilter.LengthFilter(4096))
        }
        dialog = OneDialog(requireContext()).setTitle(if (replace) R.string.soloist_change else R.string.soloist_enter).setView(view)
            .setNeutralButton(R.string.soloist_get_key_short) { _, _ -> open("https://developer.spotify.com/dashboard/soloist") }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.soloist_save, null)
            .create().apply {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                setOnDismissListener { field.text.clear() }
                show()
                getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val key = field.text.toString().trim()
                    if (key.isBlank()) field.error = getString(R.string.soloist_key_invalid)
                    else {
                        SoloistSetup.save(requireContext(), key)
                        dismiss()
                    }
                }
            }
    }

    override fun onDestroyView() {
        dialog?.dismiss()
        dialog = null
        super.onDestroyView()
    }
}
