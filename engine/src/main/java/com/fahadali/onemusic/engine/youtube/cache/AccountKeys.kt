package com.fahadali.onemusic.engine.youtube.cache

import com.fahadali.onemusic.engine.account.AccountState
import java.security.MessageDigest

/**
 * The opaque key the online caches are filed under: the first 16 hex digits of the SHA-256 of the signed-in identity's stable id
 * (its data sync id, else the login's own id with the identity's), or [ANON] when nothing is signed in. Never a cookie, token,
 * e-mail address or name, so a cache file name and its contents say nothing about whose it is.
 */
object AccountKeys {
    const val ANON = "anon"

    fun of(state: AccountState): String = when (state) {
        is AccountState.SignedIn -> hash(state.profile.dataSyncId?.takeIf { it.isNotBlank() } ?: "${state.account.accountId}/${state.profile.profileId}")
        else -> ANON
    }

    /** The login [state] belongs to (its account id), or null when nothing is signed in. */
    fun loginOf(state: AccountState): String? = when (state) {
        is AccountState.SignedIn -> state.account.accountId
        is AccountState.Expired -> state.account.accountId
        else -> null
    }

    /** Every login [state] still keeps. */
    fun loginsKept(state: AccountState): Set<String> = when (state) {
        is AccountState.SignedIn -> state.accounts.mapTo(HashSet()) { it.accountId }
        is AccountState.Expired -> state.accounts.mapTo(HashSet()) { it.accountId }
        else -> emptySet()
    }

    fun hash(stableId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(stableId.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }
}
