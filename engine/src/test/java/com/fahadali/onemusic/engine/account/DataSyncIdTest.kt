package com.fahadali.onemusic.engine.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DataSyncIdTest {

    @Test
    fun theDelegatedHalfIsTheActiveIdentity() {
        assertEquals("b", normalizeDataSyncId("a||b"))
    }

    @Test
    fun aPlainAccountKeepsItsOwnHalf() {
        assertEquals("x", normalizeDataSyncId("x||"))
        assertEquals("x", normalizeDataSyncId("x"))
    }

    @Test
    fun blankAndNullAreNoIdentity() {
        assertNull(normalizeDataSyncId(null))
        assertNull(normalizeDataSyncId(""))
        assertNull(normalizeDataSyncId("   "))
        assertNull(normalizeDataSyncId("||"))
    }
}
