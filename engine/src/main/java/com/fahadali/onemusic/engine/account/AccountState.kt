package com.fahadali.onemusic.engine.account

import com.fahadali.onemusic.engine.runtime.RuntimeKey
import com.fahadali.onemusic.engine.runtime.RuntimeState
import kotlinx.coroutines.flow.StateFlow

/** A signed-in login as the screens show it. The email is shown on the Accounts page only. */
data class AccountSummary(
    val accountId: String,
    val name: String,
    val email: String,
    val avatar: String?,
) {
    override fun toString(): String = "AccountSummary(accountId=$accountId)"
}

/** Whether YouTube Music is signed in to, as [AccountManager] has it. */
sealed interface AccountState {

    /** The stored accounts are being read (at start). Local playback never waits for it. */
    data object Restoring : AccountState

    /** No account: YouTube Music plays signed out. */
    data object SignedOut : AccountState

    /** Signed in to [account], acting as [profile]; [profiles] are the identities it can act as, [accounts] every login kept. */
    data class SignedIn(
        val account: AccountSummary,
        val profile: YouTubeProfile,
        val profiles: List<YouTubeProfile>,
        val accounts: List<AccountSummary>,
    ) : AccountState

    /** YouTube stopped accepting [account]'s session (refused again after one refresh): it plays signed out until signed in again. */
    data class Expired(
        val account: AccountSummary,
        val accounts: List<AccountSummary>,
    ) : AccountState
}

/**
 * What the screens ask of the accounts: [AccountManager], or a stand-in in tests. Every call is safe from the main thread (the work
 * happens on the manager's own thread) and none blocks it.
 */
interface Accounts {
    val state: StateFlow<AccountState>

    /** A switch of account or identity is running: the rows that started it show a spinner. */
    val busy: StateFlow<Boolean>

    /** Readies the sign-in page's cookie jar for [mode]: emptied of Google's cookies to sign in, the active account's to switch channel. */
    suspend fun prepareWebSession(mode: WebSessionMode)

    /** A session taken from the sign-in page: checked with YouTube, then stored and used. A failure leaves everything as it was. */
    suspend fun onWebSession(session: CapturedSession, mode: WebSessionMode): Result<Unit>

    /** The identities the active login can act as, asked of YouTube (once, or again with [force]); the stored ones without a network. */
    suspend fun loadChannels(force: Boolean = false): List<YouTubeProfile>

    /** Acts as the active login's identity [profileId]. */
    suspend fun selectProfile(profileId: String)

    /** Makes the stored login [accountId] the active one. */
    suspend fun switchAccount(accountId: String)

    /** Signs out of the active login: with others kept, only this one is removed; the last one takes every trace with it. */
    suspend fun signOut()
}

/** The account state mirrored for the parts of the app that only read it (the playback service's features). */
val ACCOUNT_STATE = RuntimeKey<AccountState>("account", AccountState.Restoring)

val RuntimeState.account: StateFlow<AccountState> get() = flow(ACCOUNT_STATE)
