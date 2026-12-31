package com.fahadali.onemusic.ui.player.motion

import android.graphics.Path
import android.graphics.PathMeasure
import androidx.core.graphics.PathParser
import kotlin.math.sqrt

/**
 * The shapes between One UI's play triangle and pause bars. The triangle is cut down its middle; each half turns into one bar. Every
 * half and every bar is traced as the same number of points along its outer edge, from one end of the cut (or the bar's inner edge)
 * to the other, so point i of a half moves straight to point i of its bar and closing the contour opens the gap between the bars
 * without a twist.
 *
 * [contours] are in the glyphs' 24 x 24 viewport: per side, the half's points and the bar's, x and y interleaved.
 */
object PlayPauseMorph {

    /** One UI's play glyph (ic_oui_control_play). */
    const val PLAY_PATH =
        "M8.762,19.519L18.011,13.476C19.148,12.82 19.148,11.18 18.011,10.524L8.762,4.481C7.626,3.825 6.205,4.645 6.205,5.957" +
            "L6.205,18.042C6.205,19.355 7.626,20.175 8.762,19.519"

    /** One UI's pause glyph (ic_oui_control_pause): two bars, the second from its last move-to. */
    const val PAUSE_PATH =
        "M8.0244,4.541L8.1694,4.5469C9.0781,4.6212 9.7974,5.3878 9.7974,6.314L9.7974,6.314L9.7974,17.685C9.7974,18.661 9.0004,19.459 " +
            "8.0244,19.459C7.0474,19.459 6.2504,18.661 6.2504,17.685L6.2504,17.685L6.2504,6.314C6.2504,5.339 7.0474,4.541 8.0244,4.541" +
            "L8.0244,4.541ZM15.9756,4.541L16.1206,4.5469C17.0294,4.6212 17.7496,5.3878 17.7496,6.314L17.7496,6.314L17.7496,17.685" +
            "C17.7496,18.661 16.9516,19.459 15.9756,19.459C14.9996,19.459 14.2026,18.661 14.2026,17.685L14.2026,17.685L14.2026,6.314" +
            "C14.2026,5.339 14.9996,4.541 15.9756,4.541L15.9756,4.541Z"

    const val VIEWPORT = 24f

    /** Points along a whole outline: dense enough for the glyphs' small rounded corners. */
    const val OUTLINE_SAMPLES = 1024

    /** Points per half and per bar. */
    const val CHAIN_SAMPLES = 256

    /** The cut, as a share of the triangle's width. */
    const val SPLIT = 0.5f

    /** Where a bar's inner edge is straight (in the viewport's height): the ends of the line each half's cut turns into. */
    const val FACE_TOP = 7f / 24f
    const val FACE_BOTTOM = 17f / 24f

    /** A point. */
    data class Point(val x: Float, val y: Float)

    /** One side of the morph: the half of the triangle and the bar it becomes, as interleaved x, y. */
    class Contour(val from: FloatArray, val to: FloatArray)

    /** Both sides, start side first. Built once per process (thousands of path measurements). */
    val contours: List<Contour> by lazy { build(PLAY_PATH, PAUSE_PATH) }

    fun build(playPath: String, pausePath: String): List<Contour> {
        val split = pausePath.lastIndexOf('M')
        val triangle = sampleOutline(PathParser.createPathFromPathData(playPath))
        val bars = listOf(
            sampleOutline(PathParser.createPathFromPathData(pausePath.substring(0, split))),
            sampleOutline(PathParser.createPathFromPathData(pausePath.substring(split))),
        )
        return fromOutlines(triangle, bars)
    }

    /** The two sides from the sampled triangle and the two sampled bars (left bar first). */
    fun fromOutlines(triangle: List<Point>, bars: List<List<Point>>): List<Contour> {
        val left = triangle.minOf { it.x }
        val right = triangle.maxOf { it.x }
        val cut = left + (right - left) * SPLIT
        return (0..1).map { side ->
            val half = clipAtCut(triangle, cut, keepLeft = side == 0)
            val onCut = half.filter { it.x == cut }
            val top = onCut.minBy { it.y }
            val bottom = onCut.maxBy { it.y }
            val bar = bars[side]
            val faceX = if (side == 0) bar.maxOf { it.x } else bar.minOf { it.x }
            val faceTop = Point(faceX, VIEWPORT * FACE_TOP)
            val faceBottom = Point(faceX, VIEWPORT * FACE_BOTTOM)
            // The left side runs bottom to top along its outer edge, the right side top to bottom: both go the outline's way round.
            if (side == 0) Contour(outerChain(half, bottom, top), outerChain(bar, faceBottom, faceTop))
            else Contour(outerChain(half, top, bottom), outerChain(bar, faceTop, faceBottom))
        }
    }

    /** [OUTLINE_SAMPLES] points evenly along [path]'s outline, clockwise on screen (y down) whichever way the path was drawn. */
    fun sampleOutline(path: Path): List<Point> {
        val measure = PathMeasure(path, true)
        val length = measure.length
        val pos = FloatArray(2)
        val points = List(OUTLINE_SAMPLES) {
            measure.getPosTan(length * it / OUTLINE_SAMPLES, pos, null)
            Point(pos[0], pos[1])
        }
        return clockwise(points)
    }

    /** [points] in clockwise order on screen: reversed when their signed area says they run the other way. */
    fun clockwise(points: List<Point>): List<Point> {
        var area = 0f
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            area += a.x * b.y - a.y * b.x
        }
        return if (area < 0f) points.asReversed() else points
    }

    /** The part of the closed outline [points] on one side of the vertical line x = [cut], with the crossing points added. */
    fun clipAtCut(points: List<Point>, cut: Float, keepLeft: Boolean): List<Point> {
        val result = ArrayList<Point>()
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            val aInside = if (keepLeft) a.x <= cut else a.x >= cut
            val bInside = if (keepLeft) b.x <= cut else b.x >= cut
            if (aInside) result.add(a)
            if (aInside != bInside) {
                val t = (cut - a.x) / (b.x - a.x)
                result.add(Point(cut, a.y + (b.y - a.y) * t))
            }
        }
        return result
    }

    /**
     * The outline [points] from the point nearest [start] round to the one nearest [end], with [start] and [end] themselves as its
     * ends, resampled to [CHAIN_SAMPLES] points evenly along its length.
     */
    fun outerChain(points: List<Point>, start: Point, end: Point): FloatArray {
        fun nearest(target: Point): Int = points.indices.minBy {
            val dx = points[it].x - target.x
            val dy = points[it].y - target.y
            dx * dx + dy * dy
        }
        val chain = ArrayList<Point>()
        chain.add(start)
        var i = nearest(start)
        val last = nearest(end)
        while (i != last) {
            chain.add(points[i])
            i = (i + 1) % points.size
        }
        chain.add(end)
        val distances = FloatArray(chain.size)
        for (j in 1 until chain.size) {
            val dx = chain[j].x - chain[j - 1].x
            val dy = chain[j].y - chain[j - 1].y
            distances[j] = distances[j - 1] + sqrt(dx * dx + dy * dy)
        }
        val result = FloatArray(CHAIN_SAMPLES * 2)
        var segment = 1
        for (j in 0 until CHAIN_SAMPLES) {
            val d = distances.last() * j / (CHAIN_SAMPLES - 1)
            while (segment < distances.size - 1 && distances[segment] < d) segment++
            val span = distances[segment] - distances[segment - 1]
            val t = if (span > 0f) (d - distances[segment - 1]) / span else 0f
            result[2 * j] = chain[segment - 1].x + (chain[segment].x - chain[segment - 1].x) * t
            result[2 * j + 1] = chain[segment - 1].y + (chain[segment].y - chain[segment - 1].y) * t
        }
        return result
    }

    /** The morph at [progress] (0 triangle, 1 bars) into [path] (rewound first), in viewport units. */
    fun shapeAt(progress: Float, into: Path, sides: List<Contour> = contours) {
        into.rewind()
        for (side in sides) {
            val from = side.from
            val to = side.to
            var i = 0
            while (i < from.size) {
                val x = from[i] + (to[i] - from[i]) * progress
                val y = from[i + 1] + (to[i + 1] - from[i + 1]) * progress
                if (i == 0) into.moveTo(x, y) else into.lineTo(x, y)
                i += 2
            }
            into.close()
        }
    }
}
