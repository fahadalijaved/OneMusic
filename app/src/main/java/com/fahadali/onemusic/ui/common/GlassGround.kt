package com.fahadali.onemusic.ui.common

import android.view.View

/**
 * A page's root under floating glass. It hears of every view in it that is drawn anew (`onDescendantInvalidated`) and passes it on
 * ([Watch.redrawn]), so the glass looks again at what is behind it whatever changed there: a cover that has loaded after the list came to
 * rest, a playing row, an item fading in. Scrolling and layouts alone did not tell: the glass kept the colour a tile had before its
 * picture came.
 */
interface GlassGround {
    val watch: Watch

    /** The glasses over one page. Nothing is allocated per call. */
    class Watch {
        private val glasses = ArrayList<FloatingGlass>(2)

        fun add(glass: FloatingGlass) {
            if (glass !in glasses) glasses += glass
        }

        fun remove(glass: FloatingGlass) {
            glasses -= glass
        }

        /** [target] is about to be drawn anew. */
        fun redrawn(target: View) {
            // The glass itself, and what stands on it, is not behind any glass: counted, two glasses would keep each other going.
            for (i in glasses.indices) if (glasses[i].carries(target)) return
            for (i in glasses.indices) glasses[i].behindRedrawn(target)
        }
    }

    companion object {
        /** The page [view] is in, or null. */
        fun of(view: View): GlassGround? {
            var at = view.parent
            while (at != null) {
                if (at is GlassGround) return at
                at = at.parent
            }
            return null
        }
    }
}
