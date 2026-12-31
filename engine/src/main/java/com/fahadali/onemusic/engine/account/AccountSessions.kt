package com.fahadali.onemusic.engine.account

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * One Google login, kept apart from every other: its own cookie, who it is, and the YouTube identities (its own channel, brand
 * channels) it can act as. [expired] is set when YouTube stopped accepting the cookie; the account stays listed until it is signed in
 * again or removed.
 *
 * Lives only in the [com.fahadali.onemusic.engine.store.SecretStore]. [toString] leaves the cookie and the email out, so a log line can
 * never carry them.
 */
@Serializable
data class GoogleAccountSession(
    val accountId: String,
    val cookie: String,
    val name: String = "",
    val email: String = "",
    val profiles: List<YouTubeProfile> = emptyList(),
    val activeProfileId: String? = null,
    val expired: Boolean = false,
) {
    /** The identity this login acts as: the chosen one, else its first. */
    val activeProfile: YouTubeProfile?
        get() = profiles.firstOrNull { it.profileId == activeProfileId } ?: profiles.firstOrNull()

    override fun toString(): String =
        "GoogleAccountSession(accountId=$accountId, profiles=${profiles.size}, activeProfileId=$activeProfileId, expired=$expired)"
}

/**
 * One Personal or Brand identity under a Google login. [pageId] is set for a brand channel; [dataSyncId] is what requests send as the
 * identity acted for; [authUser] says which login in the cookie jar.
 */
@Serializable
data class YouTubeProfile(
    val profileId: String,
    val name: String,
    val handle: String = "",
    val avatar: String? = null,
    val pageId: String? = null,
    val dataSyncId: String? = null,
    val authUser: String? = null,
    val isBrandAccount: Boolean = false,
) {
    /** Made up from a name before YouTube reported the real identity ([profileId]); dropped once the real one is known. */
    val isPlaceholder: Boolean get() = profileId.startsWith(PLACEHOLDER_PREFIX)
}

/** Every identity of every login, in a stable order: the logins as they were added, then each one's identities in its own order. */
fun flattenedProfiles(accounts: List<GoogleAccountSession>): List<Pair<String, String>> =
    accounts.flatMap { account -> account.profiles.map { account.accountId to it.profileId } }

/** The identity before or after the given one in [flattenedProfiles]; null at either end (no wrapping) or when it is not listed. */
fun adjacentProfile(
    accounts: List<GoogleAccountSession>,
    accountId: String?,
    profileId: String?,
    forward: Boolean,
): Pair<String, String>? {
    val items = flattenedProfiles(accounts)
    val index = items.indexOf(accountId to profileId)
    if (index < 0) return null
    return items.getOrNull(index + if (forward) 1 else -1)
}

/** A login's id: its data sync id when there is one, else a hash of the cookie (never the cookie itself), so it can be logged. */
internal fun sessionId(cookie: String, dataSyncId: String?): String =
    dataSyncId?.takeIf { it.isNotBlank() } ?: sha256(cookie).take(24)

/** An identity's id: the brand page, else the data sync id, else a placeholder made from the name. */
internal fun profileId(pageId: String?, dataSyncId: String?, name: String): String =
    pageId ?: dataSyncId ?: "$PLACEHOLDER_PREFIX${sha256(name).take(16)}"

private const val PLACEHOLDER_PREFIX = "profile:"

private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }
