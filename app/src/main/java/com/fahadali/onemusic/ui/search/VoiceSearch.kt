package com.fahadali.onemusic.ui.search

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.fahadali.onemusic.R

/**
 * Saying what to search for: the phone's own speech page listens and gives the words back ([onWords]), so the app itself never records
 * anything and needs no microphone permission. Made with its activity ([ComponentActivity.registerForActivityResult] wants that).
 */
class VoiceSearch(private val activity: ComponentActivity, private val onWords: (String) -> Unit) {

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull { it.isNotBlank() }?.let { onWords(it.trim()) }
    }

    /** Whether this phone has something that listens (without it the button is not offered). */
    val available: Boolean by lazy { ask().resolveActivity(activity.packageManager) != null }

    fun listen() {
        try {
            launcher.launch(ask())
        } catch (_: ActivityNotFoundException) {
            // Turned off since it was looked up.
        }
    }

    private fun ask() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, activity.getString(R.string.search_hint))
}
