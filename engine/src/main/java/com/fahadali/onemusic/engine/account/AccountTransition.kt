package com.fahadali.onemusic.engine.account

import kotlinx.serialization.Serializable

/**
 * An account switch in progress, written down before it starts ([AccountTransitionJournal]) so that a process killed halfway is found
 * at the next start, instead of leaving two accounts' state mixed in the one shared session.
 */
@Serializable
data class AccountTransition(
    val from: String?,
    val to: String,
    val startedAt: Long,
)

/** What a recorded switch means at the next start. Plain functions, free of Android, so they are tested directly. */
object AccountTransitionRules {

    /** No switch, or the switch reached its target: nothing to do. */
    fun isComplete(transition: AccountTransition?, activeAccountId: String?): Boolean =
        transition == null || (transition.to == activeAccountId && transition.to.isNotBlank())

    /** The target became active before the record was cleared: the record is stale and can go. */
    fun shouldClear(transition: AccountTransition?, activeAccountId: String?): Boolean =
        transition != null && transition.to == activeAccountId

    /** The target is still signed in: the switch can be finished. */
    fun isRecoverable(transition: AccountTransition?, availableAccountIds: Set<String>): Boolean =
        transition != null && transition.to in availableAccountIds

    /** The target is gone: go back to where the switch started from (when that is known). */
    fun rollbackTarget(transition: AccountTransition?, availableAccountIds: Set<String>): String? =
        if (transition != null && transition.to !in availableAccountIds) transition.from else null
}
