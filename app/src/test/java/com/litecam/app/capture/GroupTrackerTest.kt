package com.litecam.app.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupTrackerTest {
    private class FakeStore : GroupTracker.Store {
        override var day = ""
        override var seq = 1
        override var shots = 0
    }

    @Test
    fun firstShotOfTheDayGoesToGroupOne() {
        val t = GroupTracker(FakeStore())
        assertEquals("20261211-1", t.claim("20261211"))
        assertEquals("20261211-1", t.claim("20261211"))
        assertEquals(GroupInfo("20261211-1", 1, 2), t.state.value)
    }

    @Test
    fun nextGroupOnlyStartsNewFolderOnTheFollowingShot() {
        val t = GroupTracker(FakeStore())
        t.claim("20261211")
        assertTrue(t.next("20261211"))
        assertEquals(GroupInfo("20261211-2", 2, 0), t.state.value)
        assertEquals("20261211-2", t.claim("20261211"))
        assertTrue(t.next("20261211"))
        assertEquals("20261211-3", t.claim("20261211"))
    }

    @Test
    fun nextGroupIsIgnoredWhenCurrentGroupIsEmpty() {
        val t = GroupTracker(FakeStore())
        assertFalse(t.next("20261211"))
        t.claim("20261211")
        assertTrue(t.next("20261211"))
        assertFalse(t.next("20261211"))
        assertEquals(2, t.state.value.seq)
    }

    @Test
    fun sequenceRestartsAtOneOnANewDay() {
        val t = GroupTracker(FakeStore())
        t.claim("20261211")
        t.next("20261211")
        t.claim("20261211")
        assertEquals("20261212-1", t.claim("20261212"))
        assertEquals(GroupInfo("20261212-1", 1, 1), t.state.value)
    }

    @Test
    fun resumesFromStoredStateAfterRestart() {
        val store = FakeStore()
        GroupTracker(store).apply { claim("20261211"); next("20261211") }
        val reopened = GroupTracker(store)
        assertEquals("20261211-2", reopened.claim("20261211"))
    }

    @Test
    fun refreshOnANewDayPreviewsGroupOne() {
        val t = GroupTracker(FakeStore())
        t.claim("20261211")
        t.refresh("20261212")
        assertEquals(GroupInfo("20261212-1", 1, 0), t.state.value)
    }
}
