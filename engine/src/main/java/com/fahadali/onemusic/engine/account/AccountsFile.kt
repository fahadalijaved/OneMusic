package com.fahadali.onemusic.engine.account

import kotlinx.serialization.Serializable

/**
 * Everything the secret store holds (`noBackupFilesDir/onemusic_secrets.bin`, schema 1): the signed-in logins in the order they were
 * added, the active login and identity, and an account switch in progress ([transition]). Cookies live here and nowhere else.
 */
@Serializable
data class AccountsFile(
    val accounts: List<GoogleAccountSession> = emptyList(),
    val activeAccountId: String? = null,
    val activeProfileId: String? = null,
    val transition: AccountTransition? = null,
) {
    /** The active login: the one chosen, else the first. */
    val active: GoogleAccountSession?
        get() = accounts.firstOrNull { it.accountId == activeAccountId } ?: accounts.firstOrNull()

    fun account(id: String?): GoogleAccountSession? = id?.let { wanted -> accounts.firstOrNull { it.accountId == wanted } }

    /** [session] added at the end, or put in place of the login with its id. */
    fun upsert(session: GoogleAccountSession): AccountsFile {
        val index = accounts.indexOfFirst { it.accountId == session.accountId }
        val next = if (index < 0) accounts + session else accounts.toMutableList().also { it[index] = session }
        return copy(accounts = next)
    }

    fun select(accountId: String?, profileId: String?): AccountsFile = copy(activeAccountId = accountId, activeProfileId = profileId)

    override fun toString(): String =
        "AccountsFile(accounts=${accounts.size}, activeAccountId=$activeAccountId, transition=${transition != null})"
}
