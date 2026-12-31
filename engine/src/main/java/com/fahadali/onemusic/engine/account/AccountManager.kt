package com.fahadali.onemusic.engine.account

import com.fahadali.onemusic.engine.net.MonotonicClock
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.store.SecretStore
import com.fahadali.onemusic.engine.youtube.LikeState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.innertube.Innertube
import com.fahadali.onemusic.engine.youtube.model.Account
import com.fahadali.onemusic.engine.youtube.model.AccountChannel
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the account manager asks YouTube: who a session is, and which channels it can act as. */
interface AccountApi {
    suspend fun account(): Result<Account>

    suspend fun channels(): Result<List<AccountChannel>>

    /** The real one: [OnlineMusic]. */
    object Online : AccountApi {
        override suspend fun account(): Result<Account> = OnlineMusic.account()

        override suspend fun channels(): Result<List<AccountChannel>> = OnlineMusic.accountChannels()
    }
}

/**
 * The process-wide YouTube session the requests are signed with: the cookie, the scope taken from a page, the channel acted as, the
 * resolver's verdicts and the ratings seen this session. [AccountManager] is the only caller; [Live] is the only code that changes them.
 */
interface YouTubeSession {
    /** Signs requests with [cookie] (null: signed out). A new cookie drops the old one's scope, visitor id and channel. */
    fun use(cookie: String?)

    /** Takes the scope the sign-in page reported (its identity, visitor id and client version). */
    fun adopt(session: CapturedSession)

    /** Acts as this identity from the next request (all null: the login's default identity). */
    fun actAs(pageId: String?, dataSyncId: String?, authUser: String?)

    /** Forgets what the stream resolver learnt under the session that just changed. */
    fun changed()

    /** Reads the session's scope again (after a refusal). Network. */
    suspend fun refreshScope()

    /** Reads the session's scope if it is not known yet. Network; fails quietly. */
    suspend fun ensureScope()

    /** Forgets the likes and dislikes seen under the session that is leaving. */
    fun forgetRatings()

    object Live : YouTubeSession {
        override fun use(cookie: String?) {
            Innertube.cookie = cookie
        }

        override fun adopt(session: CapturedSession) = Innertube.adoptSessionScope(
            pageId = session.pageId,
            dataSyncId = session.dataSyncId,
            authUser = session.authUser,
            visitorData = session.visitorData,
            clientVersion = session.clientVersion,
            loggedIn = session.loggedIn,
        )

        override fun actAs(pageId: String?, dataSyncId: String?, authUser: String?) = Innertube.selectChannel(pageId, dataSyncId, authUser)

        override fun changed() = StreamResolver.onSessionChanged()

        override suspend fun refreshScope() = Innertube.refreshSessionScope()

        override suspend fun ensureScope() = Innertube.ensureSessionScope()

        override fun forgetRatings() = LikeState.clear()
    }
}

/**
 * The signed-in YouTube Music accounts, and the only writer of the session every YouTube request is signed with ([YouTubeSession]):
 * the cookie, the page scope, the channel acted as, and the stream resolver's session verdicts, always in that order.
 *
 * Every change runs on one thread ([dispatcher], one at a time) and one at a time ([lock]): sign-in, switching account or channel,
 * signing out, the refresh after a refusal and the restore at start all touch the same process-wide session, and two of them
 * interleaved would sign one account's requests with another's identity. A switch of account is written down first and cleared last
 * ([AccountTransitionJournal]), so one cut short by the process dying is finished (or undone) at the next [restore].
 *
 * Stored in the [SecretStore] only. Cookies and emails are never logged; account ids are hashes and may be.
 */
class AccountManager(
    private val store: SecretStore<AccountsFile>,
    private val cookies: WebCookies,
    private val scope: CoroutineScope,
    private val api: AccountApi = AccountApi.Online,
    private val session: YouTubeSession = YouTubeSession.Live,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val monotonic: () -> Long = { MonotonicClock.nowMs() },
) : Accounts {

    private val lock = Mutex()
    private val mutableState = MutableStateFlow<AccountState>(AccountState.Restoring)
    override val state: StateFlow<AccountState> = mutableState.asStateFlow()

    private val mutableBusy = MutableStateFlow(false)
    override val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()

    private val journal = AccountTransitionJournal(
        read = { store.load().transition },
        write = { value ->
            store.update { it.copy(transition = value) }
            store.flush()
        },
        now = wallClock,
    )

    /** A captured session is being checked with YouTube: a refusal then belongs to the candidate, never to the stored account. */
    @Volatile private var validating = false

    /** The stored account is being asked whether it still works (after a second refusal). */
    @Volatile private var verifying = false

    /** When the scope was last refreshed after a refusal, and for which login. */
    private var refreshedAt: Long? = null
    private var refreshedFor: String? = null

    /** The login whose channels were asked of YouTube this run. */
    private var channelsLoadedFor: String? = null

    private suspend fun <T> serial(block: suspend () -> T): T = withContext(dispatcher) { lock.withLock { block() } }

    /** Reads the stored accounts at start, finishes or undoes a switch cut short, and signs requests as the active login. */
    suspend fun restore() {
        serial {
            try {
                recoverPendingTransition()
                var file = store.load()
                val active = file.active
                if (active != null && file.account(file.activeAccountId) == null) {
                    file = file.select(active.accountId, active.activeProfile?.profileId)
                    save(file)
                }
                applySession(file)
                publish(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TrackLog.w(TAG, "restoring the accounts failed: ${e::class.simpleName}")
                mutableState.value = AccountState.SignedOut
            }
        }
        if (state.value is AccountState.SignedIn) scope.launch { session.ensureScope() }
    }

    override suspend fun prepareWebSession(mode: WebSessionMode) = serial {
        when (mode) {
            WebSessionMode.SIGN_IN -> cookies.clearGoogle()
            WebSessionMode.SWITCH_CHANNEL -> store.load().active?.cookie?.let(cookies::install) ?: Unit
        }
    }

    override suspend fun onWebSession(session: CapturedSession, mode: WebSessionMode): Result<Unit> {
        if (!session.loggedIn || !AuthCookies.hasApiSid(session.cookie)) return Result.failure(IllegalStateException("not signed in"))
        // Never cut short by the caller: a check cancelled after the account was stored would leave the stored file ahead of the
        // session requests are signed with. It ends on its own, within ACCOUNT_TIMEOUT_MS.
        val result = withContext(NonCancellable) { serial { acceptWebSession(session, mode) } }
        if (result.isSuccess) scope.launch { runCatching { loadChannels(force = true) } }
        return result
    }

    private suspend fun acceptWebSession(captured: CapturedSession, mode: WebSessionMode): Result<Unit> {
        val before = store.load()
        val wasSignedIn = state.value is AccountState.SignedIn
        validating = true
        try {
            // The exact cookie and identity are checked before any of it is stored: a half-finished channel choice stored first
            // became a lasting, broken "Personal" account.
            session.use(captured.cookie)
            session.adopt(captured)
            session.actAs(captured.pageId, captured.dataSyncId, captured.authUser)
            val account = withTimeoutOrNull(ACCOUNT_TIMEOUT_MS) {
                var result = api.account()
                if (result.isFailure) {
                    delay(ACCOUNT_RETRY_MS)
                    result = api.account()
                }
                result.getOrNull()
            }
            if (account == null) {
                TrackLog.w(TAG, "the captured session was not accepted; the previous one is back")
                restoreSession(before)
                return Result.failure(IllegalStateException("account not confirmed"))
            }
            // A channel switch is another identity of the same login, never a new login. A fresh sign-in whose email matches a
            // stored login updates that one instead of adding a second after its cookies rotated.
            val accountId = when (mode) {
                WebSessionMode.SWITCH_CHANNEL -> before.active?.accountId
                WebSessionMode.SIGN_IN -> before.accounts.firstOrNull {
                    account.email.isNotBlank() && it.email.equals(account.email, ignoreCase = true)
                }?.accountId ?: sessionId(captured.cookie, null)
            }
            if (accountId == null) {
                restoreSession(before)
                return Result.failure(IllegalStateException("no account to switch the channel of"))
            }
            val previous = before.account(accountId)
            val profile = YouTubeProfile(
                profileId = profileId(captured.pageId, captured.dataSyncId, account.name),
                name = account.name,
                handle = account.email,
                avatar = account.thumbnailUrl,
                pageId = captured.pageId,
                dataSyncId = captured.dataSyncId,
                authUser = captured.authUser,
                isBrandAccount = captured.pageId != null,
            )
            // A placeholder identity (made from a name before the channel existed) goes once a real one is known.
            val real = profile.pageId != null || profile.dataSyncId != null
            val profiles = previous?.profiles.orEmpty().filterNot { known ->
                known.profileId == profile.profileId || (real && known.isPlaceholder)
            } + profile
            val stored = GoogleAccountSession(
                accountId = accountId,
                cookie = captured.cookie,
                name = previous?.name?.takeIf { mode == WebSessionMode.SWITCH_CHANNEL && it.isNotBlank() } ?: account.name,
                email = account.email.ifBlank { previous?.email.orEmpty() },
                profiles = profiles,
                activeProfileId = profile.profileId,
            )
            val next = before.upsert(stored).select(accountId, profile.profileId)
            if (!save(next)) {
                restoreSession(before)
                return Result.failure(IllegalStateException("could not store the account"))
            }
            session.actAs(profile)
            // Every verdict and rating so far belongs to the identity that was active before this one.
            session.changed()
            if (wasSignedIn) session.forgetRatings()
            channelsLoadedFor = null
            refreshedAt = null
            publish(next)
            // The session now lives in the encrypted store only: the page's jar (plain files under app_webview/) lets it go. A channel
            // switch puts the stored cookie back into the jar when the page opens again.
            runCatching { cookies.clearGoogle() }
            TrackLog.i(TAG, "signed in as account $accountId (${if (profile.isBrandAccount) "brand channel" else "own channel"})")
            return Result.success(Unit)
        } catch (e: CancellationException) {
            restoreSession(before)
            throw e
        } catch (e: Exception) {
            TrackLog.w(TAG, "taking the session failed: ${e::class.simpleName}")
            restoreSession(before)
            return Result.failure(e)
        } finally {
            validating = false
        }
    }

    /** Puts request signing back exactly as [file] has it, the scope a candidate brought with it dropped even under the same cookie. */
    private fun restoreSession(file: AccountsFile) {
        session.use(null)
        applySession(file)
    }

    override suspend fun loadChannels(force: Boolean): List<YouTubeProfile> {
        val signedIn = state.value as? AccountState.SignedIn ?: return emptyList()
        val accountId = signedIn.account.accountId
        if (!force && channelsLoadedFor == accountId) return signedIn.profiles
        val channels = api.channels().getOrNull() ?: return signedIn.profiles
        return serial {
            val file = store.load()
            if (file.active?.accountId != accountId || file.active?.expired == true) return@serial file.active?.profiles.orEmpty()
            val next = withDetectedProfiles(file, channels)
            if (next != file) save(next)
            channelsLoadedFor = accountId
            val before = file.active?.activeProfile?.profileId
            val after = next.active?.activeProfile
            if (after != null && after.profileId != before) session.actAs(after)
            publish(next)
            next.active?.profiles.orEmpty()
        }
    }

    /**
     * The channels YouTube reports added to the active login's identities. A placeholder identity stored before its channel existed is
     * dropped once YouTube reports any channel; an empty or partial answer never drops the identity in use.
     */
    private fun withDetectedProfiles(file: AccountsFile, channels: List<AccountChannel>): AccountsFile {
        val current = file.active ?: return file
        val detected = channels.map { channel ->
            YouTubeProfile(
                profileId = profileId(channel.pageId, channel.dataSyncId, channel.name),
                name = channel.name,
                handle = channel.subtitle,
                avatar = channel.thumbnailUrl,
                pageId = channel.pageId,
                dataSyncId = channel.dataSyncId,
                isBrandAccount = channel.pageId != null,
            )
        }
        val stale = if (detected.isEmpty()) emptySet() else current.profiles.filter { it.isPlaceholder }.map { it.profileId }.toSet()
        val profiles = current.profiles.filter { known ->
            known.profileId !in stale && detected.none { it.profileId == known.profileId }
        } + detected.map { found ->
            // Keeps what only the captured page knew: which login in the cookie jar it is.
            val authUser = current.profiles.firstOrNull { it.profileId == found.profileId }?.authUser
            if (authUser != null && found.authUser == null) found.copy(authUser = authUser) else found
        }
        val selected = when {
            current.activeProfileId != null && current.activeProfileId !in stale -> current.activeProfileId
            current.activeProfileId in stale -> detected.singleOrNull()?.profileId
            else -> null
        } ?: profiles.firstOrNull()?.profileId
        val updated = current.copy(profiles = profiles, activeProfileId = selected)
        val next = file.upsert(updated)
        return if (file.activeAccountId == current.accountId) next.select(current.accountId, selected) else next
    }

    override suspend fun selectProfile(profileId: String) {
        busy {
            serial {
                val file = store.load()
                file.active?.let { select(file, it.accountId, profileId) }
            }
        }
    }

    /** Steps to the identity before or after the active one, across logins; false at either end. */
    suspend fun stepProfile(forward: Boolean): Boolean = busy {
        serial {
            val file = store.load()
            val target = adjacentProfile(file.accounts, file.active?.accountId, file.active?.activeProfile?.profileId, forward)
                ?: return@serial false
            select(file, target.first, target.second)
            true
        }
    }

    /** Acts as [profileId] of login [accountId], which may be another login than the active one. */
    private suspend fun select(file: AccountsFile, accountId: String, profileId: String) {
        val source = file.account(accountId) ?: return
        if (source.expired) return
        val profile = source.profiles.firstOrNull { it.profileId == profileId } ?: return
        val active = file.active
        if (active?.accountId == accountId && active.activeProfile?.profileId == profileId && state.value is AccountState.SignedIn) return
        val next = file.upsert(source.copy(activeProfileId = profileId)).select(accountId, profileId)
        save(next)
        session.use(source.cookie)
        session.actAs(profile)
        session.changed()
        session.forgetRatings()
        publish(next)
        scope.launch { session.ensureScope() }
    }

    override suspend fun switchAccount(accountId: String) {
        busy { serial { switchTo(accountId) } }
    }

    /**
     * Makes [targetId] the active login without removing the one left. The switch is recorded before anything is detached and cleared
     * after the target is active, so a process killed in between is finished at the next [restore] instead of leaving the two logins'
     * session state mixed.
     */
    private suspend fun switchTo(targetId: String) {
        val file = store.load()
        if (targetId.isBlank() || targetId == file.active?.accountId) return
        val target = file.account(targetId) ?: return
        // Checked before anything is detached: finding out only afterwards that there is nothing to act as would leave the old login
        // half torn down and the record replaying a switch that can never finish.
        val profile = target.activeProfile ?: return
        val from = file.active?.accountId
        journal.begin(from, targetId)
        if (from != null) {
            session.forgetRatings()
            cookies.clearGoogle()
        }
        val next = store.load().upsert(target.copy(activeProfileId = profile.profileId)).select(targetId, profile.profileId)
        save(next)
        applySession(next)
        session.changed()
        channelsLoadedFor = null
        refreshedAt = null
        journal.clear()
        publish(store.load())
        TrackLog.i(TAG, "switched to account $targetId")
        if (!target.expired) scope.launch { session.ensureScope() }
    }

    /** A switch recorded and not cleared: finished when its target is still there, else undone. Only the stored state is fixed here. */
    private suspend fun recoverPendingTransition() {
        val transition = journal.pending() ?: return
        val file = store.load()
        val available = file.accounts.map { it.accountId }.toSet()
        when {
            AccountTransitionRules.shouldClear(transition, file.activeAccountId) -> Unit
            AccountTransitionRules.isRecoverable(transition, available) -> {
                // The login being left may still be in the sign-in page's jar.
                cookies.clearGoogle()
                val target = file.account(transition.to)!!
                save(file.select(target.accountId, target.activeProfile?.profileId))
                TrackLog.i(TAG, "finished an account switch cut short")
            }
            else -> {
                val source = AccountTransitionRules.rollbackTarget(transition, available)?.let(file::account)
                if (source != null) save(file.select(source.accountId, source.activeProfile?.profileId))
                TrackLog.i(TAG, "undid an account switch whose target is gone")
            }
        }
        journal.clear()
    }

    /** Removes login [accountId]. The next login takes over; with none left this is a full sign-out. */
    suspend fun removeAccount(accountId: String) {
        busy { serial { remove(accountId) } }
    }

    private suspend fun remove(accountId: String) {
        val file = store.load()
        val remaining = file.accounts.filterNot { it.accountId == accountId }
        if (remaining.size == file.accounts.size) return
        val fallback = remaining.firstOrNull() ?: return signOutCompletely()
        cookies.clearGoogle()
        val wasActive = file.active?.accountId == accountId
        val next = if (wasActive) {
            file.copy(accounts = remaining).select(fallback.accountId, fallback.activeProfile?.profileId)
        } else {
            file.copy(accounts = remaining)
        }
        save(next)
        if (wasActive) {
            applySession(next)
            session.changed()
            session.forgetRatings()
            channelsLoadedFor = null
            refreshedAt = null
            if (!fallback.expired) scope.launch { session.ensureScope() }
        }
        publish(next)
    }

    override suspend fun signOut() {
        busy {
            serial {
                val file = store.load()
                val current = file.active?.accountId
                if (current != null && file.accounts.size > 1) remove(current) else signOutCompletely()
            }
        }
    }

    /** The last login goes: the stored file, the ratings, the sign-in page's cookies, the session and the resolver's verdicts. */
    private suspend fun signOutCompletely() {
        if (!store.clear()) TrackLog.w(TAG, "the accounts file could not be removed")
        session.forgetRatings()
        cookies.clearGoogle()
        session.use(null)
        session.changed()
        session.actAs(null)
        channelsLoadedFor = null
        refreshedAt = null
        refreshedFor = null
        mutableState.value = AccountState.SignedOut
        TrackLog.i(TAG, "signed out")
    }

    /**
     * What a request YouTube refused (401 or 403) while signed in asks for. The first refusal refreshes the session's scope and is
     * worth one more try (true). Another one soon after asks YouTube who the session is: still refused, the account is [Expired] and
     * requests go out signed out; any other answer leaves it as it is. Never true during a sign-in: the refusal belongs to the
     * candidate being checked.
     */
    suspend fun onUnauthorized(): Boolean {
        if (validating || verifying) return false
        val decision = serial {
            val active = store.load().active ?: return@serial Refusal.IGNORE
            if (active.expired || state.value !is AccountState.SignedIn) return@serial Refusal.IGNORE
            val now = monotonic()
            val last = refreshedAt
            if (last != null && refreshedFor == active.accountId && now - last < REFRESH_WINDOW_MS) {
                Refusal.VERIFY
            } else {
                refreshedAt = now
                refreshedFor = active.accountId
                Refusal.REFRESH
            }
        }
        return when (decision) {
            Refusal.IGNORE -> false
            Refusal.REFRESH -> {
                session.refreshScope()
                true
            }
            Refusal.VERIFY -> {
                verifying = true
                val answer = try {
                    api.account()
                } finally {
                    verifying = false
                }
                if (answer.isFailure && answer.exceptionOrNull().isRefusal()) serial { expireActive() }
                false
            }
        }
    }

    private enum class Refusal { IGNORE, REFRESH, VERIFY }

    private suspend fun expireActive() {
        val file = store.load()
        val active = file.active ?: return
        if (active.expired) return
        val next = file.upsert(active.copy(expired = true))
        save(next)
        applySession(next)
        session.changed()
        session.forgetRatings()
        publish(next)
        TrackLog.w(TAG, "YouTube no longer accepts account ${active.accountId}; signed out until it signs in again")
    }

    /** Signs requests as the active login of [file] (nothing for none or an expired one). */
    private fun applySession(file: AccountsFile) {
        val active = file.active?.takeUnless { it.expired }
        session.use(active?.cookie)
        session.actAs(active?.let { file.activeProfileOf(it) })
    }

    private fun YouTubeSession.actAs(profile: YouTubeProfile?) = actAs(profile?.pageId, profile?.dataSyncId, profile?.authUser)

    private fun AccountsFile.activeProfileOf(account: GoogleAccountSession): YouTubeProfile? =
        account.profiles.firstOrNull { it.profileId == activeProfileId && activeAccountId == account.accountId } ?: account.activeProfile

    private fun publish(file: AccountsFile) {
        mutableState.value = stateOf(file)
    }

    private fun stateOf(file: AccountsFile): AccountState {
        val active = file.active ?: return AccountState.SignedOut
        val summaries = file.accounts.map { it.summary() }
        if (active.expired) return AccountState.Expired(active.summary(), summaries)
        val profile = file.activeProfileOf(active)
            ?: YouTubeProfile(profileId(null, null, active.name), active.name, active.email)
        val profiles = active.profiles.ifEmpty { listOf(profile) }
        return AccountState.SignedIn(active.summary(), profile, profiles, summaries)
    }

    private fun GoogleAccountSession.summary() = AccountSummary(
        accountId = accountId,
        name = name.ifBlank { activeProfile?.name.orEmpty() },
        email = email,
        avatar = profiles.firstOrNull { !it.isBrandAccount }?.avatar ?: activeProfile?.avatar,
    )

    private suspend fun save(file: AccountsFile): Boolean {
        store.update { file } ?: return false
        return store.flush()
    }

    private suspend fun <T> busy(block: suspend () -> T): T {
        mutableBusy.value = true
        try {
            return block()
        } finally {
            mutableBusy.value = false
        }
    }

    private fun Throwable?.isRefusal(): Boolean {
        val text = this?.message ?: return false
        return text.contains("401") || text.contains("403")
    }

    private companion object {
        const val TAG = "OM/Accounts"

        /** How long a sign-in waits for YouTube to confirm who the session is. */
        const val ACCOUNT_TIMEOUT_MS = 20_000L

        /** The pause before asking a second time. */
        const val ACCOUNT_RETRY_MS = 750L

        /** A second refusal within this time of a refresh means the refresh did not help. */
        const val REFRESH_WINDOW_MS = 5 * 60_000L
    }
}
