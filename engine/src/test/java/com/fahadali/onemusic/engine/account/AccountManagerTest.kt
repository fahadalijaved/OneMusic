package com.fahadali.onemusic.engine.account

import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.store.SecretStore
import com.fahadali.onemusic.engine.youtube.model.Account
import com.fahadali.onemusic.engine.youtube.model.AccountChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AccountManagerTest {

    @get:Rule val folder = TemporaryFolder()

    /** Stands in for the process-wide session; a new cookie drops the scope and channel, as the real one does. */
    private class FakeSession : YouTubeSession {
        var cookie: String? = null
        var channel: Triple<String?, String?, String?>? = null
        var adopted: CapturedSession? = null
        var changes = 0
        var refreshes = 0
        var ensures = 0
        var ratingsForgotten = 0

        override fun use(cookie: String?) {
            if (this.cookie != cookie) {
                adopted = null
                channel = null
            }
            this.cookie = cookie
        }

        override fun adopt(session: CapturedSession) {
            adopted = session
        }

        override fun actAs(pageId: String?, dataSyncId: String?, authUser: String?) {
            channel = if (pageId == null && dataSyncId == null) null else Triple(pageId, dataSyncId, authUser)
        }

        override fun changed() {
            changes++
        }

        override suspend fun refreshScope() {
            refreshes++
        }

        override suspend fun ensureScope() {
            ensures++
        }

        override fun forgetRatings() {
            ratingsForgotten++
        }
    }

    private class FakeCookies : WebCookies {
        var jar: String? = "SAPISID=left-in-the-page"
        var clears = 0
        var onClear: () -> Unit = {}

        override fun clearGoogle() {
            onClear()
            clears++
            jar = null
        }

        override fun install(cookie: String) {
            jar = cookie
        }

        override fun read(origin: String): String? = jar
    }

    private class FakeApi : AccountApi {
        /** Answers to [account], in order; when they run out, [next]. */
        val answers = ArrayDeque<Result<Account>>()
        var next: suspend () -> Result<Account> = { Result.failure(IOException("no answer")) }
        var channelList: Result<List<AccountChannel>> = Result.success(emptyList())
        var accountCalls = 0

        override suspend fun account(): Result<Account> {
            accountCalls++
            return answers.removeFirstOrNull() ?: next()
        }

        override suspend fun channels(): Result<List<AccountChannel>> = channelList
    }

    private val session = FakeSession()
    private val cookies = FakeCookies()
    private val api = FakeApi()
    private val file: File get() = SecretStore.fileIn(folder.root)

    /** The codec only marks the bytes: what matters here is what is stored, not how it is hidden. */
    private object Marked : JsonFileStore.Codec {
        override fun encode(plain: ByteArray) = byteArrayOf(1) + plain
        override fun decode(stored: ByteArray): ByteArray {
            if (stored.firstOrNull() != 1.toByte()) throw IOException("not ours")
            return stored.copyOfRange(1, stored.size)
        }
    }

    private fun TestScope.secrets(scope: CoroutineScope = backgroundScope) =
        SecretStore(file, AccountsFile.serializer(), ::AccountsFile, scope, StandardTestDispatcher(testScheduler), Marked)

    private fun TestScope.manager(clock: () -> Long = { testScheduler.currentTime }) = AccountManager(
        store = secrets(),
        cookies = cookies,
        scope = backgroundScope,
        api = api,
        session = session,
        dispatcher = StandardTestDispatcher(testScheduler),
        wallClock = { 1_000L },
        monotonic = clock,
    )

    /** What is on disk now, read as the next process would. */
    private fun onDisk(): AccountsFile? = if (!file.exists()) null else
        JsonFileStore.json.decodeFromString(AccountsFile.serializer(), String(Marked.decode(file.readBytes())))

    private fun TestScope.seed(value: AccountsFile) {
        val text = JsonFileStore.json.encodeToString(AccountsFile.serializer(), value)
        file.writeBytes(Marked.encode(text.replaceFirst("{", "{\"schemaVersion\":1,").toByteArray()))
    }

    private fun captured(cookie: String, pageId: String? = null, dataSyncId: String? = "sync-1", authUser: String? = "0") =
        CapturedSession(cookie, pageId, dataSyncId, authUser, "visitor", "1.20260101", loggedIn = true)

    private fun profile(id: String, name: String = id, pageId: String? = null, dataSyncId: String? = id) =
        YouTubeProfile(id, name, pageId = pageId, dataSyncId = dataSyncId, isBrandAccount = pageId != null)

    private fun account(id: String, vararg profiles: YouTubeProfile, email: String = "$id@example.com") =
        GoogleAccountSession(id, "SAPISID=$id-cookie", id.uppercase(), email, profiles.toList(), profiles.firstOrNull()?.profileId)

    private fun signedIn(m: AccountManager) = m.state.value as AccountState.SignedIn

    @Test
    fun nothingStoredRestoresSignedOut() = runTest {
        val m = manager()
        assertEquals(AccountState.Restoring, m.state.value)
        m.restore()
        assertEquals(AccountState.SignedOut, m.state.value)
        assertNull(session.cookie)
    }

    @Test
    fun aSignInIsCheckedStoredAndUsed() = runTest {
        val m = manager()
        m.restore()
        api.answers += Result.success(Account("Ann", "ann@example.com", "https://example.com/a.png"))
        val result = m.onWebSession(captured("SAPISID=ann-1"), WebSessionMode.SIGN_IN)
        assertTrue(result.isSuccess)
        val state = signedIn(m)
        assertEquals("Ann", state.account.name)
        assertEquals("sync-1", state.profile.profileId)
        assertEquals("SAPISID=ann-1", session.cookie)
        assertEquals(Triple(null, "sync-1", "0"), session.channel)
        assertEquals(1, session.changes)
        val stored = onDisk()!!
        assertEquals(1, stored.accounts.size)
        assertEquals("SAPISID=ann-1", stored.accounts.single().cookie)
        assertEquals(stored.accounts.single().accountId, stored.activeAccountId)
    }

    @Test
    fun aSignInLeavesNoSessionInThePagesJar() = runTest {
        val m = manager()
        m.restore()
        api.answers += Result.success(Account("Ann", "ann@example.com", null))
        assertTrue(m.onWebSession(captured("SAPISID=ann-1"), WebSessionMode.SIGN_IN).isSuccess)
        assertEquals(1, cookies.clears)
        assertNull("the session lives only in the encrypted store", cookies.jar)
    }

    @Test
    fun aSignInWhoseCallerGoesAwayStillFinishes() = runTest {
        val m = manager()
        m.restore()
        val answer = CompletableDeferred<Result<Account>>()
        api.next = { answer.await() }
        val caller = launch { m.onWebSession(captured("SAPISID=ann-1"), WebSessionMode.SIGN_IN) }
        runCurrent()
        caller.cancel()
        answer.complete(Result.success(Account("Ann", "ann@example.com", null)))
        // Suspends the test until the check, which no longer has a caller, has stored and published the account.
        m.state.first { it is AccountState.SignedIn }
        assertEquals("Ann", signedIn(m).account.name)
        assertEquals("SAPISID=ann-1", session.cookie)
        assertEquals("SAPISID=ann-1", onDisk()!!.accounts.single().cookie)
    }

    @Test
    fun aSessionWithoutASigningCookieIsRefusedWithoutAsking() = runTest {
        val m = manager()
        m.restore()
        assertTrue(m.onWebSession(captured("SID=only"), WebSessionMode.SIGN_IN).isFailure)
        assertEquals(0, api.accountCalls)
        assertEquals(AccountState.SignedOut, m.state.value)
    }

    @Test
    fun aRefusedCandidatePutsThePreviousSessionBackExactly() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a-brand", pageId = "page-a", dataSyncId = "sync-a"))), "a", "a-brand"))
        val m = manager()
        m.restore()
        val before = m.state.value
        val stored = onDisk()
        api.answers += Result.failure(IOException("HTTP 500"))
        api.answers += Result.failure(IOException("HTTP 500"))
        val result = m.onWebSession(captured("SAPISID=b-cookie", dataSyncId = "sync-b"), WebSessionMode.SIGN_IN)
        assertTrue(result.isFailure)
        assertEquals("asked once more after a pause", 2, api.accountCalls)
        assertEquals("SAPISID=a-cookie", session.cookie)
        assertEquals(Triple("page-a", "sync-a", null), session.channel)
        assertNull("the candidate's scope is gone", session.adopted)
        assertEquals(before, m.state.value)
        assertEquals(stored, onDisk())
    }

    @Test
    fun aSameCookieCandidateDoesNotKeepItsScope() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1"))
        val m = manager()
        m.restore()
        api.next = { Result.failure(IOException("HTTP 500")) }
        assertTrue(m.onWebSession(captured("SAPISID=a-cookie", pageId = "other"), WebSessionMode.SWITCH_CHANNEL).isFailure)
        assertNull(session.adopted)
        assertEquals(Triple(null, "a1", null), session.channel)
    }

    @Test
    fun aSignInThatNeverAnswersGivesUpAfterTwentySeconds() = runTest {
        val m = manager()
        m.restore()
        api.next = { awaitCancellation() }
        val start = testScheduler.currentTime
        assertTrue(m.onWebSession(captured("SAPISID=x"), WebSessionMode.SIGN_IN).isFailure)
        assertEquals(20_000L, testScheduler.currentTime - start)
        assertEquals(AccountState.SignedOut, m.state.value)
        assertNull(session.cookie)
        assertFalse(file.exists())
    }

    @Test
    fun aMatchingEmailUpdatesTheStoredAccount() = runTest {
        seed(AccountsFile(listOf(account("a", profile("sync-1"), email = "Ann@Example.com")), "a", "sync-1"))
        val m = manager()
        m.restore()
        api.answers += Result.success(Account("Ann", "ann@example.com", null))
        assertTrue(m.onWebSession(captured("SAPISID=rotated"), WebSessionMode.SIGN_IN).isSuccess)
        val stored = onDisk()!!
        assertEquals(1, stored.accounts.size)
        assertEquals("a", stored.accounts.single().accountId)
        assertEquals("SAPISID=rotated", stored.accounts.single().cookie)
        assertEquals(1, session.ratingsForgotten)
    }

    @Test
    fun aPlaceholderIdentityGoesOnceTheRealOneIsKnown() = runTest {
        val placeholder = YouTubeProfile(profileId(null, null, "Ann"), "Ann")
        assertTrue(placeholder.isPlaceholder)
        seed(AccountsFile(listOf(GoogleAccountSession("a", "SAPISID=a", "Ann", "ann@example.com", listOf(placeholder), placeholder.profileId)), "a", placeholder.profileId))
        val m = manager()
        m.restore()
        api.answers += Result.success(Account("Ann", "ann@example.com", null))
        assertTrue(m.onWebSession(captured("SAPISID=a", dataSyncId = "real-sync"), WebSessionMode.SWITCH_CHANNEL).isSuccess)
        val profiles = onDisk()!!.accounts.single().profiles
        assertEquals(listOf("real-sync"), profiles.map { it.profileId })
    }

    @Test
    fun detectedChannelsReplaceAPlaceholderAndKeepTheIdentityInUse() = runTest {
        val placeholder = YouTubeProfile(profileId(null, null, "Ann"), "Ann")
        seed(AccountsFile(listOf(GoogleAccountSession("a", "SAPISID=a", "Ann", "", listOf(placeholder), placeholder.profileId)), "a", placeholder.profileId))
        val m = manager()
        m.restore()
        api.channelList = Result.success(listOf(AccountChannel("Ann", "@ann", null, null, "sync-own", activeOnWeb = true)))
        val profiles = m.loadChannels(force = true)
        assertEquals(listOf("sync-own"), profiles.map { it.profileId })
        assertEquals("sync-own", signedIn(m).profile.profileId)
        assertEquals(Triple(null, "sync-own", null), session.channel)
        // An empty answer never drops what is there.
        api.channelList = Result.success(emptyList())
        assertEquals(listOf("sync-own"), m.loadChannels(force = true).map { it.profileId })
        // Offline: the stored identities.
        api.channelList = Result.failure(IOException("offline"))
        assertEquals(listOf("sync-own"), m.loadChannels(force = true).map { it.profileId })
    }

    @Test
    fun choosingAChannelActsAsItAndForgetsTheOldOnesRatings() = runTest {
        seed(AccountsFile(listOf(account("a", profile("own"), profile("brand", pageId = "page-b", dataSyncId = "sync-b"))), "a", "own"))
        val m = manager()
        m.restore()
        m.selectProfile("brand")
        assertEquals("brand", signedIn(m).profile.profileId)
        assertEquals(Triple("page-b", "sync-b", null), session.channel)
        assertEquals(1, session.changes)
        assertEquals(1, session.ratingsForgotten)
        assertEquals("brand", onDisk()!!.activeProfileId)
        assertFalse(m.busy.value)
    }

    @Test
    fun aSwitchIsRecordedFirstAndClearedLast() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1")), account("b", profile("b1"))), "a", "a1"))
        val m = manager()
        m.restore()
        var recordedWhenDetaching: AccountTransition? = null
        cookies.onClear = { recordedWhenDetaching = onDisk()?.transition }
        m.switchAccount("b")
        assertEquals(AccountTransition("a", "b", 1_000L), recordedWhenDetaching)
        val stored = onDisk()!!
        assertNull(stored.transition)
        assertEquals("b", stored.activeAccountId)
        assertEquals("SAPISID=b-cookie", session.cookie)
        assertEquals(Triple(null, "b1", null), session.channel)
        assertEquals("b", signedIn(m).account.accountId)
        assertEquals(1, session.changes)
    }

    @Test
    fun aSwitchCutShortIsFinishedAtTheNextStart() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1")), account("b", profile("b1"))), "a", "a1", AccountTransition("a", "b", 5L)))
        val m = manager()
        m.restore()
        assertEquals("b", signedIn(m).account.accountId)
        assertEquals("SAPISID=b-cookie", session.cookie)
        assertEquals(1, cookies.clears)
        val stored = onDisk()!!
        assertNull(stored.transition)
        assertEquals("b", stored.activeAccountId)
    }

    @Test
    fun aSwitchToALoginNowGoneIsUndone() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1", AccountTransition("a", "c", 5L)))
        val m = manager()
        m.restore()
        assertEquals("a", signedIn(m).account.accountId)
        assertNull(onDisk()!!.transition)
        assertEquals("a", onDisk()!!.activeAccountId)
    }

    @Test
    fun signingOutWithTwoAccountsRemovesOnlyTheActiveOne() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1")), account("b", profile("b1"))), "b", "b1"))
        val m = manager()
        m.restore()
        m.signOut()
        val state = signedIn(m)
        assertEquals("a", state.account.accountId)
        assertEquals(listOf("a"), onDisk()!!.accounts.map { it.accountId })
        assertEquals("SAPISID=a-cookie", session.cookie)
        assertEquals(1, cookies.clears)
    }

    @Test
    fun signingOutOfTheLastAccountClearsEverything() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1"))
        val m = manager()
        m.restore()
        m.signOut()
        assertEquals(AccountState.SignedOut, m.state.value)
        assertFalse("the secrets file is gone", file.exists())
        assertNull(session.cookie)
        assertNull(session.channel)
        assertNull(cookies.jar)
        assertEquals(1, session.ratingsForgotten)
        assertEquals(1, session.changes)
        // The next process starts signed out too.
        session.cookie = "stale"
        val next = manager()
        next.restore()
        assertEquals(AccountState.SignedOut, next.state.value)
        assertNull(session.cookie)
    }

    @Test
    fun aRefusalRefreshesOnceThenTheAccountExpires() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1"))
        val m = manager()
        m.restore()
        assertTrue(m.onUnauthorized())
        assertEquals(1, session.refreshes)
        api.answers += Result.failure(IOException("HTTP 401"))
        assertFalse(m.onUnauthorized())
        assertEquals(1, session.refreshes)
        assertTrue(m.state.value is AccountState.Expired)
        assertNull(session.cookie)
        assertTrue(onDisk()!!.accounts.single().expired)
        // Expired stays expired at the next start, signed out.
        session.cookie = null
        val next = manager()
        next.restore()
        assertTrue(next.state.value is AccountState.Expired)
        assertNull(session.cookie)
        // Signing in again brings it back.
        api.answers += Result.success(Account("A", "a@example.com", null))
        assertTrue(next.onWebSession(captured("SAPISID=fresh", dataSyncId = "a1"), WebSessionMode.SIGN_IN).isSuccess)
        assertEquals("a", signedIn(next).account.accountId)
        assertFalse(onDisk()!!.accounts.single().expired)
    }

    @Test
    fun aSecondRefusalThatTheAccountAnswersDoesNotExpireIt() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1"))
        val m = manager()
        m.restore()
        assertTrue(m.onUnauthorized())
        api.answers += Result.success(Account("A", "a@example.com", null))
        assertFalse(m.onUnauthorized())
        assertTrue(m.state.value is AccountState.SignedIn)
        api.answers += Result.failure(IOException("Unable to resolve host"))
        assertFalse(m.onUnauthorized())
        assertTrue("offline is not a refusal", m.state.value is AccountState.SignedIn)
    }

    @Test
    fun aRefusalLongAfterTheLastRefreshRefreshesAgain() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1"))
        var now = 0L
        val m = manager(clock = { now })
        m.restore()
        assertTrue(m.onUnauthorized())
        now += 10 * 60_000L
        assertTrue(m.onUnauthorized())
        assertEquals(2, session.refreshes)
    }

    @Test
    fun aRefusalWhileACandidateIsCheckedIsNotTheStoredAccounts() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1"))
        val m = manager()
        m.restore()
        var answeredDuringCheck: Boolean? = null
        api.next = {
            answeredDuringCheck = m.onUnauthorized()
            Result.failure(IOException("HTTP 401"))
        }
        assertTrue(m.onWebSession(captured("SAPISID=b"), WebSessionMode.SIGN_IN).isFailure)
        assertEquals(false, answeredDuringCheck)
        assertEquals(0, session.refreshes)
        assertTrue(m.state.value is AccountState.SignedIn)
    }

    @Test
    fun restoreSignsRequestsAsTheStoredIdentity() = runTest {
        seed(AccountsFile(listOf(account("a", profile("own"), profile("brand", pageId = "p", dataSyncId = "s"))), "a", "brand"))
        val m = manager()
        m.restore()
        runCurrent()
        assertEquals("SAPISID=a-cookie", session.cookie)
        assertEquals(Triple("p", "s", null), session.channel)
        assertEquals("brand", signedIn(m).profile.profileId)
        assertEquals(2, signedIn(m).profiles.size)
        assertEquals(1, session.ensures)
        assertEquals("restoring changes no verdicts", 0, session.changes)
    }

    @Test
    fun preparingThePageEmptiesOrFillsItsJar() = runTest {
        seed(AccountsFile(listOf(account("a", profile("a1"))), "a", "a1"))
        val m = manager()
        m.restore()
        m.prepareWebSession(WebSessionMode.SWITCH_CHANNEL)
        assertEquals("SAPISID=a-cookie", cookies.jar)
        m.prepareWebSession(WebSessionMode.SIGN_IN)
        assertNull(cookies.jar)
    }
}
