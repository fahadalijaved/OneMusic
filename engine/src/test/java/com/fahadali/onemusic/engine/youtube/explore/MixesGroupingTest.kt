package com.fahadali.onemusic.engine.youtube.explore

import com.fahadali.onemusic.engine.youtube.model.KeyedMix
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MixesGroupingTest {

    private var next = 0
    private fun mix(english: String, shown: String = english) = KeyedMix(ShelfItem(shown, "", null, null, "VLRD${next++}"), english)

    @Test
    fun theNamedMixesAreStationsInAFixedOrder() {
        val sections = groupMixes(listOf(mix("Replay Mix"), mix("Discover Mix"), mix("My Supermix"), mix("New Release Mix")))
        assertEquals(listOf("My Supermix", "Discover Mix", "New Release Mix", "Replay Mix"), sections.stations.map { it.title })
        assertTrue(sections.moods.isEmpty())
    }

    @Test
    fun aMoodsSupermixGoesAheadOfItsNumberedMixes() {
        val sections = groupMixes(listOf(mix("Feel Good Mix 2"), mix("Feel Good Supermix"), mix("Feel Good Mix 1"), mix("Chill Mix 1")))
        assertEquals(listOf("feel good", "chill"), sections.moods.map { it.key })
        assertEquals("Feel Good", sections.moods[0].name)
        assertEquals(listOf("Feel Good Supermix", "Feel Good Mix 1", "Feel Good Mix 2"), sections.moods[0].items.map { it.title })
    }

    @Test
    fun myMixesStayTheListenersOwn() {
        val sections = groupMixes(listOf(mix("My Mix 1"), mix("My Mix 2"), mix("Late Night Grooves")))
        assertEquals(listOf("My Mix 1", "My Mix 2", "Late Night Grooves"), sections.yours.map { it.title })
        assertTrue(sections.moods.isEmpty())
    }

    @Test
    fun aHeadingInAnotherLanguageIsTheCommonPrefixOfTheShownTitles() {
        val sections = groupMixes(listOf(mix("Chill Mix 1", "Mix Détente 1"), mix("Chill Mix 2", "Mix Détente 2")))
        assertEquals("Mix Détente", sections.moods.single().name)
        val one = groupMixes(listOf(mix("Focus Mix 1", "Konzentration-Mix 1")))
        assertEquals("Konzentration-Mix", one.moods.single().name)
    }

    @Test
    fun aRepeatedCardIsCountedOnce() {
        val card = mix("Discover Mix")
        assertEquals(1, groupMixes(listOf(card, card)).stations.size)
        assertTrue(groupMixes(emptyList()).isEmpty)
    }
}
