package com.fahadali.onemusic.ui.onboarding

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.runtime.NetworkState

/** Where the first run's YouTube Music page is in signing in. Kept through rotation and folding. */
enum class SignInPhase {
    /** Nothing asked yet, or the sign-in page was closed. */
    IDLE,

    /** The sign-in page is open, or what it took is being stored. */
    SIGNING_IN,

    /** The sign-in page could not be used. */
    FAILED,
}

/** What the YouTube Music page shows. */
sealed interface SignInStep {
    /** Sign in is offered. */
    data object Idle : SignInStep

    /** No network: Sign in is greyed out, and a line says why (it follows the network as it changes). */
    data object Offline : SignInStep

    /** The pill waits. */
    data object SigningIn : SignInStep

    /** A line says it did not work; the pill offers Try again. */
    data object Failed : SignInStep

    /** The account is shown, and the pill is Start. */
    data class Done(val name: String, val avatar: String?) : SignInStep

    companion object {
        fun of(network: NetworkState, account: AccountState, phase: SignInPhase): SignInStep = when {
            account is AccountState.SignedIn ->
                Done(account.profile.name.ifBlank { account.account.name }, account.profile.avatar ?: account.account.avatar)
            phase == SignInPhase.SIGNING_IN -> SigningIn
            network == NetworkState.OFFLINE -> Offline
            phase == SignInPhase.FAILED -> Failed
            else -> Idle
        }
    }
}
