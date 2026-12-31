package com.fahadali.onemusic.ui.library.delete

import android.content.IntentSender
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Deleting songs' files from the phone, the way each Android version allows it:
 *  - Android 11 and later: one system dialog for all of them ([System.deleteRequest]); the system deletes them when the user agrees.
 *  - Android 10: our own confirmation, then each file; a file another app made needs the user's consent first
 *    ([Outcome.NeedsConsent]: the system's dialog), after which it is tried again.
 *  - Android 8 and 9: our own confirmation, the storage write permission (part of the storage permission the app already has), then
 *    each file.
 * [System] is what the phone does (a fake in tests). Only one deletion runs at a time; [finish] reports how many went.
 *
 * The files are deleted one after another on [io] (each is a MediaStore call that also removes the file), never on the main thread;
 * the dialogs and the report come back on [scope]. While a system dialog is up, [waiting] says what the flow waits for, so a screen
 * made again meanwhile (a fold, a rotation) can carry on from the dialog's answer ([resume]).
 */
class DeleteFlow(
    private val system: System,
    private val sdk: Int = Build.VERSION.SDK_INT,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main.immediate),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    /** What deleting one file came to. */
    sealed interface Outcome {
        data object Deleted : Outcome

        data object Failed : Outcome

        /** Android 10: another app's file; the user has to agree first ([sender]: the system's dialog). */
        data class NeedsConsent(val sender: IntentSender) : Outcome
    }

    /** What the phone does for the flow. */
    interface System {
        /** Our dialog: delete [count] songs? [answer] gets true for Delete, false when the dialog goes away without it. */
        fun confirm(count: Int, answer: (Boolean) -> Unit)

        /** Android 11+: the system's delete request for [uris] (its dialog). */
        fun deleteRequest(uris: List<Uri>): IntentSender?

        /** Deletes [uri] directly. Called on the IO threads. */
        fun delete(uri: Uri): Outcome

        /** Shows the system dialog [sender]; [then] gets whether the user agreed. */
        fun launch(sender: IntentSender, then: (Boolean) -> Unit)

        /** Android 8 and 9: the storage write permission; [then] gets whether it is there. */
        fun requestWrite(then: (Boolean) -> Unit)

        /** The deletion is over: [deleted] files went, [failed] could not be deleted (a refusal counts as neither). */
        fun finished(deleted: Int, failed: Int)
    }

    /** What the flow waits for while a system dialog is up: enough to carry on from its answer on a screen made again. */
    sealed interface Waiting {
        /** Android 11+: the system's delete request for [count] files. */
        data class Request(val count: Int) : Waiting

        /** Android 8 and 9: the storage write permission, before deleting [uris]. */
        data class Write(val uris: List<Uri>) : Waiting

        /** Android 10: the user's consent for the first of [uris]; [deleted] and [failed] so far. */
        data class Consent(val uris: List<Uri>, val deleted: Int, val failed: Int) : Waiting
    }

    /** A deletion is running (its dialogs are up, or files are being deleted). */
    var running = false
        private set

    /** What a system dialog that is up now is for; null when none is. */
    var waiting: Waiting? = null
        private set

    /** Deletes the files of [uris], asking first. */
    fun start(uris: List<Uri>) {
        if (uris.isEmpty() || running) return
        running = true
        when {
            sdk >= Build.VERSION_CODES.R -> {
                val sender = system.deleteRequest(uris)
                if (sender == null) return finish(0, uris.size)
                await(sender, Waiting.Request(uris.size))
            }
            sdk == Build.VERSION_CODES.Q -> system.confirm(uris.size) { go -> if (go) delete(uris, 0, 0) else finish(0, 0) }
            else -> system.confirm(uris.size) { go ->
                if (!go) {
                    finish(0, 0)
                } else {
                    waiting = Waiting.Write(uris)
                    system.requestWrite { granted -> answered(Waiting.Write(uris), granted) }
                }
            }
        }
    }

    /**
     * The answer to a system dialog that this flow's screen asked for before it was made again ([waiting] of the flow then): the
     * deletion carries on here.
     */
    fun resume(waited: Waiting, agreed: Boolean) {
        if (running) return
        running = true
        answered(waited, agreed)
    }

    private fun await(sender: IntentSender, waited: Waiting) {
        waiting = waited
        system.launch(sender) { ok -> answered(waited, ok) }
    }

    private fun answered(waited: Waiting, agreed: Boolean) {
        waiting = null
        when (waited) {
            is Waiting.Request -> if (agreed) finish(waited.count, 0) else finish(0, 0)
            is Waiting.Write -> if (agreed) delete(waited.uris, 0, 0) else finish(0, waited.uris.size)
            is Waiting.Consent ->
                if (agreed) delete(waited.uris, waited.deleted, waited.failed, consented = true)
                else delete(waited.uris.drop(1), waited.deleted, waited.failed)
        }
    }

    /**
     * Deletes [uris] in order on [io], counting on from [deleted] and [failed]; [consented]: the user has just agreed to the first
     * one, which was refused once. Stops at a file that needs consent (its dialog) and carries on from its answer.
     */
    private fun delete(uris: List<Uri>, deleted: Int, failed: Int, consented: Boolean = false) {
        scope.launch {
            var gone = deleted
            var lost = failed
            val stop = withContext(io) {
                for ((i, uri) in uris.withIndex()) {
                    when (val outcome = system.delete(uri)) {
                        Outcome.Deleted -> gone++
                        Outcome.Failed -> lost++
                        is Outcome.NeedsConsent -> if (consented && i == 0) lost++ else return@withContext i to outcome.sender
                    }
                }
                null
            }
            if (stop == null) finish(gone, lost) else await(stop.second, Waiting.Consent(uris.drop(stop.first), gone, lost))
        }
    }

    private fun finish(deleted: Int, failed: Int) {
        running = false
        waiting = null
        system.finished(deleted, failed)
    }
}
