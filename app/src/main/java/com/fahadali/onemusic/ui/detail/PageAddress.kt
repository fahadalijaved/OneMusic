package com.fahadali.onemusic.ui.detail

import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.browse.BrowsePageViewModel
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import com.fahadali.onemusic.ui.youtube.OnlineDetailViewModel

/**
 * A page the main screen opens over its tabs: what kind of page, and what it is of ([args], the arguments of its fragment). It goes into
 * an intent ([intent]) for whoever is not on the main screen: another screen of the app, a widget, a shortcut, a notification.
 */
class PageAddress(val kind: Kind, val args: Bundle = Bundle()) {

    enum class Kind {
        /** Of the phone's library: an album, an artist, a folder, a genre, a composer, a playlist. */
        LIBRARY,

        /** An album, a playlist or an artist on YouTube Music. */
        ONLINE,

        /** Cards of YouTube Music: Explore, Charts, a mood, one shelf's all. */
        CARDS,
        DOWNLOADS,
        LISTENING,
    }

    /** What the page is of, by which one page is told from the next. */
    private val subject: List<String?>
        get() = when (kind) {
            Kind.LIBRARY -> listOf(args.getString(DetailFragment.KEY))
            Kind.ONLINE -> listOf(args.getString(OnlineDetailViewModel.KEY_ID))
            Kind.CARDS -> CARDS.map(args::getString)
            Kind.DOWNLOADS, Kind.LISTENING -> emptyList()
        }

    override fun equals(other: Any?) = other is PageAddress && other.kind == kind && other.subject == subject

    override fun hashCode() = 31 * kind.hashCode() + subject.hashCode()

    override fun toString() = "$kind$subject"

    fun fragment(): OpenedPage = when (kind) {
        Kind.LIBRARY -> DetailFragment()
        Kind.ONLINE -> OnlineDetailFragment()
        Kind.CARDS -> BrowsePageFragment()
        Kind.DOWNLOADS -> DownloadsPageFragment()
        Kind.LISTENING -> ListeningFragment()
    }.also { it.arguments = args }

    /**
     * The main screen with this page on it, whatever stood above the main screen gone. [alone]: the pages opened on it before go too, as
     * for a page that is asked for from outside the app.
     *
     * The arguments are extras of their own, not a bundle within the bundle: a shortcut on the home screen does not give one of those back.
     */
    fun intent(context: Context, alone: Boolean = false): Intent = Intent(context, MainActivity::class.java)
        .putExtras(args)
        .putExtra(EXTRA_PAGE, kind.name)
        .putExtra(EXTRA_ALONE, alone)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    companion object {
        private const val EXTRA_PAGE = "com.fahadali.onemusic.extra.PAGE"
        private const val EXTRA_ALONE = "com.fahadali.onemusic.extra.PAGE_ALONE"
        private val CARDS = listOf(BrowsePageViewModel.KEY_KIND, BrowsePageViewModel.KEY_ID, BrowsePageViewModel.KEY_PARAMS, BrowsePageViewModel.KEY_TITLE)

        /** The page [intent] asks for, and whether it is to be the only one; asked for once. */
        fun takeFrom(intent: Intent?): Pair<PageAddress, Boolean>? {
            val name = intent?.getStringExtra(EXTRA_PAGE) ?: return null
            val alone = intent.getBooleanExtra(EXTRA_ALONE, false)
            intent.removeExtra(EXTRA_PAGE)
            intent.removeExtra(EXTRA_ALONE)
            val kind = Kind.entries.firstOrNull { it.name == name } ?: return null
            return PageAddress(kind, intent.extras ?: Bundle()) to alone
        }
    }
}
