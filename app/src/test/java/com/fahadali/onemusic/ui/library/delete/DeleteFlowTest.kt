package com.fahadali.onemusic.ui.library.delete

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Deleting songs on each Android version: who asks, what is deleted, what is reported. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DeleteFlowTest {

    private val uris = listOf(Uri.parse("content://media/external/audio/media/1"), Uri.parse("content://media/external/audio/media/2"))

    private fun sender(): IntentSender = PendingIntent.getActivity(
        ApplicationProvider.getApplicationContext(), 0, Intent(), PendingIntent.FLAG_IMMUTABLE,
    ).intentSender

    private class Phone(
        var confirmAnswer: Boolean = true,
        var launchAnswer: Boolean = true,
        var writeGranted: Boolean = true,
        val outcomes: MutableMap<Uri, MutableList<DeleteFlow.Outcome>> = HashMap(),
        var request: IntentSender? = null,
    ) : DeleteFlow.System {
        val log = ArrayList<String>()
        var result: Pair<Int, Int>? = null

        override fun confirm(count: Int, answer: (Boolean) -> Unit) {
            log += "confirm $count"
            answer(confirmAnswer)
        }

        override fun deleteRequest(uris: List<Uri>): IntentSender? {
            log += "request ${uris.size}"
            return request
        }

        override fun delete(uri: Uri): DeleteFlow.Outcome {
            log += "delete ${uri.lastPathSegment}"
            return outcomes[uri]?.removeFirstOrNull() ?: DeleteFlow.Outcome.Deleted
        }

        override fun launch(sender: IntentSender, then: (Boolean) -> Unit) {
            log += "launch"
            then(launchAnswer)
        }

        override fun requestWrite(then: (Boolean) -> Unit) {
            log += "write"
            then(writeGranted)
        }

        override fun finished(deleted: Int, failed: Int) {
            result = deleted to failed
        }
    }

    /** A flow that runs its IO and its answers in line, so each test reads straight through. */
    private fun deleteFlow(phone: DeleteFlow.System, sdk: Int) = DeleteFlow(phone, sdk, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)

    @Test
    fun android11AndLaterAskTheSystemOnceForAll() {
        val phone = Phone(request = sender())
        val flow = deleteFlow(phone, Build.VERSION_CODES.R)
        flow.start(uris)
        assertEquals(listOf("request 2", "launch"), phone.log)
        assertEquals(2 to 0, phone.result)
        assertFalse(flow.running)
    }

    @Test
    fun android11RefusedDeletesNothingAndSaysNothing() {
        val phone = Phone(request = sender(), launchAnswer = false)
        deleteFlow(phone, Build.VERSION_CODES.TIRAMISU).start(uris)
        assertEquals(0 to 0, phone.result)
    }

    @Test
    fun android10ConfirmsThenAsksForAnotherAppsFile() {
        val consent = DeleteFlow.Outcome.NeedsConsent(sender())
        val phone = Phone(outcomes = hashMapOf(uris[1] to mutableListOf(consent, DeleteFlow.Outcome.Deleted)))
        deleteFlow(phone, Build.VERSION_CODES.Q).start(uris)
        assertEquals(listOf("confirm 2", "delete 1", "delete 2", "launch", "delete 2"), phone.log)
        assertEquals(2 to 0, phone.result)
    }

    @Test
    fun android10ConsentRefusedSkipsThatFile() {
        val consent = DeleteFlow.Outcome.NeedsConsent(sender())
        val phone = Phone(launchAnswer = false, outcomes = hashMapOf(uris[0] to mutableListOf(consent)))
        deleteFlow(phone, Build.VERSION_CODES.Q).start(uris)
        assertEquals(1 to 0, phone.result)
    }

    @Test
    fun android10CancelledAtTheConfirmation() {
        val phone = Phone(confirmAnswer = false)
        deleteFlow(phone, Build.VERSION_CODES.Q).start(uris)
        assertEquals(listOf("confirm 2"), phone.log)
        assertEquals(0 to 0, phone.result)
    }

    @Test
    fun android9ConfirmsGetsTheWritePermissionThenDeletes() {
        val phone = Phone(outcomes = hashMapOf(uris[0] to mutableListOf(DeleteFlow.Outcome.Failed)))
        deleteFlow(phone, Build.VERSION_CODES.P).start(uris)
        assertEquals(listOf("confirm 2", "write", "delete 1", "delete 2"), phone.log)
        assertEquals(1 to 1, phone.result)
    }

    @Test
    fun android8WithoutTheWritePermissionDeletesNothing() {
        val phone = Phone(writeGranted = false)
        deleteFlow(phone, Build.VERSION_CODES.O).start(uris)
        assertEquals(listOf("confirm 2", "write"), phone.log)
        assertEquals(0 to 2, phone.result)
    }

    @Test
    fun oneDeletionAtATime() {
        val phone = object : DeleteFlow.System by Phone() {
            var asked = 0
            override fun confirm(count: Int, answer: (Boolean) -> Unit) {
                asked++
            }
        }
        val flow = deleteFlow(phone, Build.VERSION_CODES.Q)
        flow.start(uris)
        flow.start(uris)
        assertEquals(1, phone.asked)
    }

    @Test
    fun aScreenMadeAgainCarriesOnFromTheDialogsAnswer() {
        // The first screen asks and goes away (a fold) while the dialog is up: its flow says what it waits for.
        val consent = DeleteFlow.Outcome.NeedsConsent(sender())
        val gone = object : DeleteFlow.System by Phone(outcomes = hashMapOf(uris[0] to mutableListOf(consent))) {
            override fun launch(sender: IntentSender, then: (Boolean) -> Unit) = Unit
        }
        val first = deleteFlow(gone, Build.VERSION_CODES.Q)
        first.start(uris)
        val waited = first.waiting as DeleteFlow.Waiting.Consent
        assertEquals(uris, waited.uris)
        // The new screen gets the answer and finishes the job.
        val phone = Phone()
        deleteFlow(phone, Build.VERSION_CODES.Q).resume(waited, agreed = true)
        assertEquals(listOf("delete 1", "delete 2"), phone.log)
        assertEquals(2 to 0, phone.result)
        // Android 11+: the system did the deleting; the answer alone is reported.
        val later = Phone()
        deleteFlow(later, Build.VERSION_CODES.R).resume(DeleteFlow.Waiting.Request(5), agreed = true)
        assertEquals(5 to 0, later.result)
    }
}
