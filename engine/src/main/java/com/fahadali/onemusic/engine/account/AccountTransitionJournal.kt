package com.fahadali.onemusic.engine.account

/**
 * The record of an account switch in progress. [begin] writes it before the switch touches anything and [clear] removes it once the
 * switch is complete; whatever is still recorded at the next start was cut short ([AccountTransitionRules] say what to do with it).
 *
 * Where it is kept is up to the caller ([read] and [write]: the accounts file in the secret store, a variable in a test). [write] must
 * not return before the record is on disk.
 */
class AccountTransitionJournal(
    private val read: suspend () -> AccountTransition?,
    private val write: suspend (AccountTransition?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** Records a switch from [from] to [to]; one already recorded is replaced. A blank target is not a switch: false, nothing written. */
    suspend fun begin(from: String?, to: String): Boolean {
        if (to.isBlank()) return false
        write(AccountTransition(from?.takeIf { it.isNotBlank() }, to, now()))
        return true
    }

    /** The switch recorded and not finished, if any. */
    suspend fun pending(): AccountTransition? = read()?.takeIf { it.to.isNotBlank() }

    suspend fun hasPending(): Boolean = pending() != null

    /** The switch is complete (or abandoned): nothing is recorded any more. */
    suspend fun clear() {
        if (read() != null) write(null)
    }
}
