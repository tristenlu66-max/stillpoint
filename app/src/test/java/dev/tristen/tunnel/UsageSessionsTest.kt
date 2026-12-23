package dev.tristen.tunnel

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageSessionsTest {
    private fun on(pkg: String, at: Long, cls: String = "Main") = UsageMark(UsageMark.Kind.RESUMED, at, pkg, cls)
    private fun off(pkg: String, at: Long, cls: String = "Main") = UsageMark(UsageMark.Kind.PAUSED, at, pkg, cls)
    private fun dark(at: Long) = UsageMark(UsageMark.Kind.SCREEN_OFF, at, "android")

    @Test fun switchingAppsMakesTwoSessions() {
        val r = UsageSessions.read(listOf(on("x", 10_000), off("x", 70_000), on("game", 70_200), off("game", 100_000)), 200_000)
        assertEquals(listOf(UsageSession("x", 10_000, 70_000), UsageSession("game", 70_200, 100_000)), r.sessions)
        assertEquals(195_000, r.resumeFrom)
    }
    @Test fun screensOfOneAppStayOneSession() {
        val r = UsageSessions.read(listOf(on("x", 10_000), off("x", 20_000), on("x", 20_300, "Detail"), off("x", 50_000, "Detail")), 90_000)
        assertEquals(listOf(UsageSession("x", 10_000, 50_000)), r.sessions)
    }
    @Test fun latePauseOfPreviousScreenIsIgnored() {
        val r = UsageSessions.read(listOf(on("x", 10_000), on("x", 20_000, "Detail"), off("x", 20_100, "Main"), dark(60_000)), 90_000)
        assertEquals(listOf(UsageSession("x", 10_000, 60_000)), r.sessions)
    }
    @Test fun screenOffEndsSessionAndReturningStartsAnother() {
        val r = UsageSessions.read(listOf(on("x", 10_000), off("x", 30_000), dark(30_100), on("x", 31_000), off("x", 60_000)), 90_000)
        assertEquals(listOf(UsageSession("x", 10_000, 30_000), UsageSession("x", 31_000, 60_000)), r.sessions)
    }
    @Test fun openSessionIsReportedSoFarAndReadAgainWhole() {
        val first = UsageSessions.read(listOf(on("douyin", 10_000)), 100_000)
        assertEquals(listOf(UsageSession("douyin", 10_000, 100_000)), first.sessions)
        assertEquals(10_000, first.resumeFrom)
        val second = UsageSessions.read(listOf(on("douyin", 10_000), off("douyin", 150_000)), 200_000)
        assertEquals(listOf(UsageSession("douyin", 10_000, 150_000)), second.sessions)
    }
    @Test fun justOpenedAppIsNotLost() {
        val r = UsageSessions.read(listOf(on("x", 99_500)), 100_000)
        assertEquals(emptyList<UsageSession>(), r.sessions)
        assertEquals(99_500, r.resumeFrom)
    }
    @Test fun strayPauseAtTheBoundaryIsIgnored() {
        assertEquals(emptyList<UsageSession>(), UsageSessions.read(listOf(off("x", 5_000)), 90_000).sessions)
    }
}
