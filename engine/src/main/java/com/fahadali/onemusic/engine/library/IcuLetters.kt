package com.fahadali.onemusic.engine.library

import android.icu.text.AlphabeticIndex
import java.util.Locale

/**
 * The phone's own index letters ([AlphabeticIndex]) for [locale], with English's A-Z added so Latin names file under their letter
 * whatever the phone's language. A name that falls under none of them (a digit, a symbol, another script with no letters of its
 * own here) is under [PlainLetters.OTHER].
 *
 * Built once per list build: the index is immutable and safe to share across threads.
 */
class IcuLetters(locale: Locale = Locale.getDefault()) : LetterIndex {

    private val index: AlphabeticIndex.ImmutableIndex<Any> = AlphabeticIndex<Any>(locale)
        .addLabels(Locale.ENGLISH)
        .buildImmutableIndex()

    override fun label(name: String): String {
        val bucket = index.getBucket(index.getBucketIndex(name)) ?: return PlainLetters.OTHER
        return if (bucket.labelType == AlphabeticIndex.Bucket.LabelType.NORMAL) bucket.label else PlainLetters.OTHER
    }
}
