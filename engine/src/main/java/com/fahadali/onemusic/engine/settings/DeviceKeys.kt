package com.fahadali.onemusic.engine.settings

/**
 * State that belongs to this phone and this install, kept in its own file ([SettingsStore.DEVICE_FILE]) that Android's backup and
 * phone-to-phone transfer leave out (res/xml/data_extraction_rules.xml, res/xml/backup_rules.xml). Restored on another phone it would
 * be wrong there: the permissions it describes are not restored with it, so the first run must show again and Android must be asked
 * afresh.
 */
object DeviceKeys {

    /** The first-run pages (welcome, permissions) were gone through; until then the app opens on them. */
    val ONBOARDING_DONE = BooleanKey("onboarding_done", false)

    /**
     * Offline mode: nothing is fetched (no streams, pages, artwork or downloads) and only what plays offline is offered. Kept per
     * device, not backed up: a restored phone starts online.
     */
    val OFFLINE_MODE = BooleanKey("offline_mode", false)

    /** Last observed website state and import totals only. No account identifier or session data. */
    val SPOTIFY_TAB_REVEALED = BooleanKey("spotify_tab_revealed", false)
    val SPOTIFY_CHECKED = LongKey("spotify_checked", 0)
    val SPOTIFY_SIGNED_IN = BooleanKey("spotify_signed_in", false)
    val SPOTIFY_IMPORTED = LongKey("spotify_imported", 0)
    val SPOTIFY_ADDED = IntKey("spotify_added", 0, 0..Int.MAX_VALUE)
    val SPOTIFY_UNMATCHED = IntKey("spotify_unmatched", 0, 0..Int.MAX_VALUE)
    val SPOTIFY_INCOMPLETE = IntKey("spotify_incomplete", 0, 0..Int.MAX_VALUE)
    val SPOTIFY_PARTIAL = BooleanKey("spotify_partial", false)

    /** What Android's answers to the music permission request tell about the next request ([PermissionRefusals]). */
    val MUSIC_ACCESS = PermissionRefusals("music_access")

    /** The same for the notification permission. */
    val NOTIFICATIONS = PermissionRefusals("notifications")

    /**
     * The first Download tap has been made: notifications were asked for then (or did not need asking), and are never asked for again
     * by a download.
     */
    val DOWNLOAD_NOTIF_ASKED = BooleanKey("download_notif_asked", false)

    /** When Smart downloads last went through its songs to the end (epoch ms; 0: never). Opening the app catches up after a day. */
    val SMART_LAST_RUN = LongKey("smart_last_run", 0L)

    /** Now Playing was last left with the lyrics in the cover's place: the next open brings them back. */
    val LYRICS_OPEN = BooleanKey("lyrics_open", false)

    /** On a large screen the queue stands open beside the player. */
    val QUEUE_BESIDE = BooleanKey("queue_beside", true)

    /** When GitHub last said which version of the app is the newest (epoch ms; 0: never). */
    val UPDATE_LOOKED = LongKey("update_looked", 0L)

    /** The newer version the listener was last told of when they opened the app: once each. */
    val UPDATE_TOLD = TextKey("update_told", most = 40)

    /** The version Android was handed to install, until it is installed or was not. */
    val UPDATE_STARTED = TextKey("update_started", most = 40)

    /** An alpha, a build for testers, has run here: [UPDATE_TESTS] counts, and its switch is there. */
    val UPDATE_TESTER = BooleanKey("update_tester", false)

    /** A tester is offered the next alphas as well, not only what comes out for everybody. */
    val UPDATE_TESTS = BooleanKey("update_tests", true)

    /** All keys, for checks over the whole set. */
    val all: List<Key<*>> = listOf(
        ONBOARDING_DONE, OFFLINE_MODE, DOWNLOAD_NOTIF_ASKED, SMART_LAST_RUN, LYRICS_OPEN, QUEUE_BESIDE,
        UPDATE_LOOKED, UPDATE_TOLD, UPDATE_STARTED, UPDATE_TESTER, UPDATE_TESTS,
        SPOTIFY_TAB_REVEALED, SPOTIFY_CHECKED, SPOTIFY_SIGNED_IN, SPOTIFY_IMPORTED, SPOTIFY_ADDED, SPOTIFY_UNMATCHED, SPOTIFY_INCOMPLETE, SPOTIFY_PARTIAL,
    ) + MUSIC_ACCESS.keys + NOTIFICATIONS.keys
}

/**
 * The stored part of a runtime permission's state. Android does not say whether it will still show its prompt for a permission that
 * is not granted, so the app works it out from its answers:
 *  - [askedWithReason]: when the prompt was last opened, Android asked for a reason to be shown (it had been refused once before);
 *  - [quietRefusals]: refusals in a row after which Android asked for no reason. A prompt dismissed with Back or a tap outside it
 *    (Android 11 and later) is one of them, and so is a refusal for good that Android made without showing a prompt;
 *  - [refusedForGood]: Android will show no prompt any more: only its settings page can grant the permission.
 */
class PermissionRefusals(prefix: String) {
    val askedWithReason = BooleanKey("${prefix}_asked_with_reason", false)
    val quietRefusals = IntKey("${prefix}_quiet_refusals", 0, 0..MAX_QUIET)
    val refusedForGood = BooleanKey("${prefix}_refused_for_good", false)

    val keys: List<Key<*>> get() = listOf(askedWithReason, quietRefusals, refusedForGood)

    companion object {
        /** After this many quiet refusals in a row the permission counts as refused for good. */
        const val MAX_QUIET = 2
    }
}
