package com.fahadali.onemusic.engine.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSessionTest {

    private val cookie = "SAPISID=x; SID=y"

    @Test
    fun aSignedInPageGivesItsIdentity() {
        val raw = """{"loggedIn":"true","pageId":null,"dataSyncId":"acct||","authUser":"1","visitorData":"v","clientVersion":"1.2"}"""
        val session = PageSession.parse(raw, cookie)!!
        assertEquals(cookie, session.cookie)
        assertNull(session.pageId)
        assertEquals("acct", session.dataSyncId)
        assertEquals("1", session.authUser)
        assertEquals("v", session.visitorData)
        assertEquals("1.2", session.clientVersion)
        assertTrue(session.loggedIn)
    }

    @Test
    fun aBrandChannelIsNamedByItsPage() {
        val raw = """{"loggedIn":"true","pageId":"page-9","dataSyncId":"acct||page-9","authUser":"0"}"""
        val session = PageSession.parse(raw, cookie)!!
        assertEquals("page-9", session.pageId)
        assertEquals("page-9", session.dataSyncId)
    }

    @Test
    fun aPageThatIsNotSignedInOrNotThereGivesNothing() {
        assertNull(PageSession.parse("""{"loggedIn":"false","dataSyncId":"x"}""", cookie))
        assertNull(PageSession.parse("null", cookie))
        assertNull(PageSession.parse(null, cookie))
        assertNull(PageSession.parse("\"{\\\"loggedIn\\\":\\\"true\\\"}\"", cookie))
        assertNull(PageSession.parse("not json", cookie))
    }

    @Test
    fun blankFieldsAreAbsent() {
        val session = PageSession.parse("""{"loggedIn":"true","pageId":"","dataSyncId":" ","authUser":""}""", cookie)!!
        assertNull(session.pageId)
        assertNull(session.dataSyncId)
        assertNull(session.authUser)
    }
}
