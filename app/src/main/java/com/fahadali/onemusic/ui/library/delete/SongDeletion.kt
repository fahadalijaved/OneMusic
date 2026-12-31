package com.fahadali.onemusic.ui.library.delete

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.core.os.bundleOf
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import com.fahadali.onemusic.R

/**
 * [DeleteFlow] on the phone, for one screen ([caller]: the activity or fragment; its launchers are registered when this is made, so
 * make it as the screen is made). [context] is asked for when a deletion starts; [done] hears how it went.
 *
 * What the flow waits for while a system dialog is up is kept in the screen's saved state: when the screen is made again meanwhile
 * (a fold, a rotation), the dialog's answer reaches the new screen, which carries the deletion on and reports it.
 */
class SongDeletion(
    private val caller: ActivityResultCaller,
    private val context: () -> Context?,
    private val done: (deleted: Int, failed: Int) -> Unit,
) : DeleteFlow.System {

    private var pendingSender: ((Boolean) -> Unit)? = null
    private var pendingWrite: ((Boolean) -> Unit)? = null

    /** The resolver of the deletion running now, taken when it starts: the files go on being deleted if the screen goes away. */
    @Volatile private var resolver: ContentResolver? = null

    private val senderLauncher = caller.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        answer(pendingSender.also { pendingSender = null }, result.resultCode == Activity.RESULT_OK)
    }

    private val writeLauncher = caller.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        answer(pendingWrite.also { pendingWrite = null }, granted)
    }

    private val flow = DeleteFlow(this)

    init {
        (caller as? SavedStateRegistryOwner)?.let { owner ->
            owner.lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onCreate(lifecycleOwner: LifecycleOwner) {
                        owner.savedStateRegistry.registerSavedStateProvider(STATE_KEY) { flow.waiting?.let(::save) ?: Bundle() }
                    }
                },
            )
        }
    }

    /** Deletes the files [uris] (content uris of the phone's media store). */
    fun delete(uris: List<Uri>) {
        resolver = context()?.applicationContext?.contentResolver
        flow.start(uris)
    }

    /** A dialog's answer: to this flow, or (the screen was made again while it was up) to the deletion the old screen saved. */
    private fun answer(then: ((Boolean) -> Unit)?, agreed: Boolean) {
        if (then != null) return then(agreed)
        val owner = caller as? SavedStateRegistryOwner ?: return
        val waited = owner.savedStateRegistry.consumeRestoredStateForKey(STATE_KEY)?.let(::restore) ?: return
        resolver = context()?.applicationContext?.contentResolver
        flow.resume(waited, agreed)
    }

    override fun confirm(count: Int, answer: (Boolean) -> Unit) {
        val ctx = context() ?: return answer(false)
        var said = false
        OneDialog(ctx)
            .removes(ctx.resources.getQuantityString(R.plurals.delete_songs_title, count, count), ctx.getString(R.string.delete_songs_message))
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.delete_confirm) { _, _ ->
                said = true
                answer(true)
            }
            .setOnDismissListener { if (!said) answer(false) }
            .show()
    }

    override fun deleteRequest(uris: List<Uri>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val ctx = context() ?: return null
        return runCatching { MediaStore.createDeleteRequest(ctx.contentResolver, uris).intentSender }.getOrNull()
    }

    override fun delete(uri: Uri): DeleteFlow.Outcome {
        val resolver = resolver ?: return DeleteFlow.Outcome.Failed
        return try {
            if (resolver.delete(uri, null, null) > 0) DeleteFlow.Outcome.Deleted else DeleteFlow.Outcome.Failed
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                DeleteFlow.Outcome.NeedsConsent(e.userAction.actionIntent.intentSender)
            } else {
                DeleteFlow.Outcome.Failed
            }
        } catch (_: IllegalArgumentException) {
            DeleteFlow.Outcome.Failed
        }
    }

    override fun launch(sender: IntentSender, then: (Boolean) -> Unit) {
        pendingSender = then
        try {
            senderLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } catch (_: RuntimeException) {
            pendingSender = null
            then(false)
        }
    }

    override fun requestWrite(then: (Boolean) -> Unit) {
        pendingWrite = then
        writeLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    override fun finished(deleted: Int, failed: Int) {
        resolver = null
        done(deleted, failed)
    }

    private companion object {
        const val STATE_KEY = "song_deletion"
        const val KIND = "kind"
        const val URIS = "uris"
        const val COUNT = "count"
        const val DELETED = "deleted"
        const val FAILED = "failed"

        fun save(waiting: DeleteFlow.Waiting): Bundle = when (waiting) {
            is DeleteFlow.Waiting.Request -> bundleOf(KIND to "request", COUNT to waiting.count)
            is DeleteFlow.Waiting.Write -> bundleOf(KIND to "write", URIS to ArrayList(waiting.uris))
            is DeleteFlow.Waiting.Consent ->
                bundleOf(KIND to "consent", URIS to ArrayList(waiting.uris), DELETED to waiting.deleted, FAILED to waiting.failed)
        }

        fun restore(state: Bundle): DeleteFlow.Waiting? {
            @Suppress("DEPRECATION")
            val uris = state.getParcelableArrayList<Uri>(URIS).orEmpty()
            return when (state.getString(KIND)) {
                "request" -> DeleteFlow.Waiting.Request(state.getInt(COUNT))
                "write" -> DeleteFlow.Waiting.Write(uris)
                "consent" -> DeleteFlow.Waiting.Consent(uris, state.getInt(DELETED), state.getInt(FAILED))
                else -> null
            }
        }
    }
}
