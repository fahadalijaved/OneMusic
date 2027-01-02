package com.fahadali.onemusic.ui.player.lyrics

import android.view.animation.PathInterpolator

/**
 * The lyrics' look and motion, in one place: the values the list, its rows and the sweep are drawn with.
 *
 * Shipped (decision 11): line focus (scale and alpha falloff), the per-line blur falloff, the word sweep with its feather,
 * follow / browse / resume with the lead scroll and stagger, the instrumental gap dots, backing vocals and duet lanes. Not drawn
 * here (deferred to the polish phase): the per-word lift, held-note growth, the glow and translation particles.
 */
object LyricsMotion {

    /** How the stack falls away from the line being sung, by distance from it; the last entry holds for every line further out. Phone: the line is read from the top. */
    val FALLOFF_ALPHA_PHONE = floatArrayOf(1f, 0.86f, 0.76f, 0.66f, 0.58f, 0.52f)

    /** The same for a wide pane, where the line sits in the middle with a few rows either side. */
    val FALLOFF_ALPHA_WIDE = floatArrayOf(1f, 0.86f, 0.76f, 0.66f, 0.56f)

    /** Blur by distance from the line being sung, in dp; the last value holds for farther lines. */
    val FALLOFF_BLUR_DP = floatArrayOf(0f, 1f, 1f, 1.7f, 2.4f)

    /** Every line while the list is scrolled by hand: one brightness, so no row is being pointed at. */
    const val BROWSING_ALPHA = 0.8f

    /** Unsynced lyrics: one brightness, nothing in focus. */
    const val UNSYNCED_ALPHA = 0.95f

    /** The playing line sits at 1; the rest sit fractionally back from it. */
    const val INACTIVE_SCALE = 0.98f

    /** A line under a finger dips, the way a button does (from the edge it is written from). */
    const val PRESSED_SCALE = 0.96f
    const val PRESS_MS = 120L

    /** What is not yet sung shows at this share of the text colour. */
    const val UNSUNG_ALPHA = 0.45f

    /** The same for dark words on a light page, which fade into it sooner. */
    const val UNSUNG_ALPHA_DARK_INK = 0.6f

    /** The sweep's leading edge fades over this width ahead of the cut, rather than ending on a hard line. */
    const val WIPE_FEATHER_DP = 30f

    /** The sweep is redrawn only when its edge moves at least this far (px). */
    const val SWEEP_STEP_PX = 0.5f

    /** The answering (backing) vocal: smaller than the lead and a shade behind it. */
    const val BACKING_SIZE_SP = 20f
    const val BACKING_LINE_HEIGHT_SP = 25f
    const val BACKING_ALPHA = 0.72f

    /** How the backing vocal comes and goes: it opens a little ahead of its first word and folds away after its last. */
    const val BACKING_OPEN_MS = 400L
    const val BACKING_CLOSE_MS = 450L
    const val BACKING_LEAD_MS = 250L
    const val BACKING_RISE_DP = 6f
    const val BACKING_REST_SCALE = 0.94f

    /** Its words reach full opacity when it is this far open (1 / 1.6). */
    const val BACKING_FADE_LEAD = 1.6f

    /** The lane kept clear on the far side of a duet line. */
    const val DUET_LANE_DP = 44f

    /** An instrumental break: a row that stands this tall (plus spacing) while it plays, nothing otherwise. */
    const val GAP_ROW_DP = 40f
    const val GAP_ROW_SPACING_DP = 16f
    const val GAP_SWELL_IN_MS = 400L
    const val GAP_SWELL_OUT_MS = 350L
    const val GAP_DOTS = 3
    const val GAP_DOT_DP = 13f
    const val GAP_DOT_GAP_DP = 5f
    const val GAP_DOT_REST_ALPHA = 0.25f
    const val GAP_REST_SCALE = 0.76f

    /** Unsynced text: a blank line is a small gap, not a row. */
    const val UNSYNCED_SPACER_DP = 14f

    /** Synced type: 34 / 41 sp, weight 800 or 700, tracking -0.7 / 34 em. Unsynced: 30 / 38 sp bold. */
    const val SYNCED_SIZE_SP = 28f
    const val SYNCED_LINE_HEIGHT_SP = 35f
    const val SYNCED_WEIGHT = 800
    const val LIGHTER_SYNCED_WEIGHT = 700
    const val SYNCED_TRACKING_EM = -0.7f / 34f
    const val UNSYNCED_SIZE_SP = 25f
    const val UNSYNCED_LINE_HEIGHT_SP = 32f
    const val UNSYNCED_WEIGHT = 700

    /** Room above and below each line (half the gap between two lines). */
    const val ROW_PAD_DP = 12f

    /** The line being read sits this far below the top of the list on a phone. */
    const val PHONE_TOP_DP = 30f

    /** The list can scroll its last line this far up (a share of its height). */
    const val BOTTOM_SHARE = 0.8f

    /** A pane at least this wide centres the line being read. */
    const val CENTRED_FROM_DP = 600

    /** The curve every hand-over runs on: away quickly, in slowly and softly. One curve for the dim, the blur, the scale and the scroll. */
    fun easing() = PathInterpolator(0.41f, 0f, 0.12f, 0.99f)

    /** How long the stack takes to settle on a new line. */
    const val SETTLE_MS = 400L

    /** The rows below the one scrolled to set off this much later each (a share of the scroll), up to [STAGGER_STEPS] rows. */
    const val STAGGER_STEPS = 3
    const val STAGGER_FRACTION = 0.06f

    /** Browsing ends this long after the list stops, when the line being sung is on screen; otherwise after [RESUME_OFF_SCREEN_MS]. */
    const val RESUME_ON_SCREEN_MS = 600L
    const val RESUME_OFF_SCREEN_MS = 5_000L

    /** A drag at least this long (dp) hides or brings back the player's controls. */
    const val CONTROLS_SCROLL_SLOP_DP = 20f

    /** Lines this close above the cut at the player's controls fade out, line by line. */
    const val EDGE_FADE_DP = 48f

    /** The player's controls slide away (and back) over this long when the lyrics go full screen. */
    const val CONTROLS_SLIDE_MS = 300L

    /** The cover goes to its corner, and what takes its place comes in, over this long. */
    const val TAKE_MS = 480L

    /** Its curve, One UI's own for what a finger sets off: moving in the first frame, and long and soft to its end. */
    fun taking() = PathInterpolator(0.22f, 0.25f, 0f, 1f)

    /** A tap may wander this many touch slops and still be a tap. */
    const val TAP_SLOP_FACTOR = 2.5f

    /** "Finding lyrics" shows under the spinner only when the search takes longer than this. */
    const val FINDING_TEXT_DELAY_MS = 600L

    /** The translation or pronunciation under a line: 20 / 25 sp, a shade behind it, tucked 6 dp up under it. */
    const val SUB_SIZE_SP = 18f
    const val SUB_LINE_HEIGHT_SP = 23f
    const val SUB_WEIGHT = 600
    const val SUB_ALPHA = 0.85f
    const val SUB_TUCK_DP = 0f

    /** The lines under the lyrics open out of the line above (their room grows, the words slide down and fade up), and fold away. */
    const val SUB_OPEN_MS = 460L
    const val SUB_CLOSE_MS = 260L

    /** How far (a share of its height) a sub line starts tucked up behind the line above as it opens. */
    const val SUB_SLIDE = 0.6f

    /** Picking lines to share: the lines step back this much from their far edge to make room for a check on each. */
    const val PICK_SCALE = 0.88f
    const val PICK_MS = 250L
    const val PICK_CHECK_DP = 22f
}
