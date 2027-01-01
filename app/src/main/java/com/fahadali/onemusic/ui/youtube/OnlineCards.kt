package com.fahadali.onemusic.ui.youtube

import android.view.View
import com.fahadali.onemusic.ui.common.snack
import androidx.fragment.app.FragmentActivity
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.browse.BrowseKind
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.NavChip
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.PageListener
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shelf.ShelfChip

/**
 * What the cards of a YouTube Music page do: a song plays ([play]), an album, playlist or artist opens its page, a mood its shelves,
 * a card of the phone's own music its library page. Offline, a dimmed card says it is not available. A long press is the card menu
 * ([CardActions]); Show all opens the shelf's every card, a chip its page.
 */
open class OnlineCards(
    private val activity: FragmentActivity,
    private val actions: CardActions,
    private val play: (Song) -> Unit,
) : PageListener {

    override fun onCard(card: ShelfCard, view: View) {
        if (card.unavailable) {
            view.snack(R.string.ytm_not_available_offline)
            return
        }
        when (val target = card.target) {
            is CardTarget.Play -> play(target.song)
            is CardTarget.Page -> OnlineDetailFragment.open(activity, target.target)
            is CardTarget.Mood -> BrowsePageFragment.open(activity, BrowseKind.MOOD, target.title, target.browseId, target.params)
            is CardTarget.Local -> DetailFragment.open(activity, target.group.key)
            is CardTarget.Kept -> DetailFragment.open(activity, target.key)
            CardTarget.None -> Unit
        }
    }

    override fun onCardMore(card: ShelfCard, anchor: View): Boolean {
        if (card.unavailable) return false
        return actions.show(card, anchor)
    }

    override fun onShowAll(header: PageItem.Header) = BrowsePageFragment.openShelf(activity, header)

    override fun onChip(chip: ShelfChip) {
        if (chip !is NavChip) return
        val kind = when (chip) {
            NavChip.EXPLORE -> BrowseKind.EXPLORE
            NavChip.CHARTS -> BrowseKind.CHARTS
            NavChip.MOODS -> BrowseKind.MOODS
            NavChip.NEW_RELEASES -> BrowseKind.NEW_RELEASES
            NavChip.MIXES -> BrowseKind.MIXES
        }
        BrowsePageFragment.open(activity, kind, activity.getString(kind.titleRes))
    }
}
