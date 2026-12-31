package com.fahadali.onemusic.ui.account

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.AccountSummary
import com.fahadali.onemusic.engine.account.Accounts
import com.fahadali.onemusic.engine.account.CapturedSession
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.engine.account.YouTubeProfile
import kotlinx.coroutines.flow.MutableStateFlow

/** The accounts as a screen test sets them: no YouTube, no storage; every call is recorded. */
class FakeAccounts(initial: AccountState = AccountState.SignedOut) : Accounts {
    override val state = MutableStateFlow(initial)
    override val busy = MutableStateFlow(false)
    val calls = ArrayList<String>()
    var webSessionResult: Result<Unit> = Result.success(Unit)

    override suspend fun prepareWebSession(mode: WebSessionMode) {
        calls += "prepare:$mode"
    }

    override suspend fun onWebSession(session: CapturedSession, mode: WebSessionMode): Result<Unit> {
        calls += "session:$mode"
        return webSessionResult
    }

    override suspend fun loadChannels(force: Boolean): List<YouTubeProfile> {
        calls += "channels"
        return (state.value as? AccountState.SignedIn)?.profiles.orEmpty()
    }

    override suspend fun selectProfile(profileId: String) {
        calls += "profile:$profileId"
    }

    override suspend fun switchAccount(accountId: String) {
        calls += "switch:$accountId"
    }

    override suspend fun signOut() {
        calls += "signOut"
        state.value = AccountState.SignedOut
    }

    companion object {
        val ALEX = AccountSummary("acct-1", "Alex Rivera", "alex.rivera@example.com", null)
        val SAM = AccountSummary("acct-2", "Sam Lee", "sam.lee@example.com", null)

        val PERSONAL = YouTubeProfile(profileId = "p-1", name = "Alex Rivera", handle = "@alexrivera", avatar = null, dataSyncId = "ds-1")
        val BAND = YouTubeProfile(profileId = "p-2", name = "Night Owls Band", avatar = null, pageId = "page-2", isBrandAccount = true)
        val PODCAST = YouTubeProfile(profileId = "p-3", name = "Rivera Sessions", handle = "@riverasessions", avatar = null, pageId = "page-3", isBrandAccount = true)

        /** Signed in as Alex's own channel, with two brand accounts, and Sam's login kept too. */
        fun signedIn(profile: YouTubeProfile = PERSONAL, accounts: List<AccountSummary> = listOf(ALEX, SAM)) =
            AccountState.SignedIn(ALEX, profile, listOf(PERSONAL, BAND, PODCAST), accounts)

        fun expired() = AccountState.Expired(ALEX, listOf(ALEX))
    }
}
