package dev.tristen.tunnel

import dev.tristen.tunnel.UsageMark.Kind.*
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageSessionsTest {
    private fun on(pkg: String, at: Long, cls: String = "Main") = UsageMark(RESUMED, at, pkg, cls)
    private fun off(pkg: String, at: Long, cls: String = "Main") = UsageMark(PAUSED, at, pkg, cls)
    private fun stop(pkg: String, at: Long, cls: String = "Main") = UsageMark(STOPPED, at, pkg, cls)
    private fun dark(at: Long) = UsageMark(SCREEN_OFF, at, "android")
    private fun light(at: Long) = UsageMark(SCREEN_ON, at, "android")
    private fun s(pkg: String, a: Long, b: Long) = UsageSession(pkg, a, b)
    private fun sessions(vararg marks: UsageMark, now: Long = 900_000) = UsageSessions.read(marks.toList(), now, "home").sessions.filter { it.packageName != "home" }

    @Test fun switchingAppsMakesTwoSessions() {
        val r = UsageSessions.read(listOf(on("x", 10_000), off("x", 70_000), on("game", 70_200), stop("x", 70_900), off("game", 100_000)), 200_000)
        assertEquals(listOf(s("x", 10_000, 70_000), s("game", 70_200, 100_000)), r.sessions)
        assertEquals(195_000, r.resumeFrom)
    }
    @Test fun screensOfOneAppStayOneSession() = assertEquals(listOf(s("x", 10_000, 50_000)),
        sessions(on("x", 10_000), off("x", 20_000), on("x", 20_300, "Detail"), stop("x", 20_900), off("x", 50_000, "Detail")))

    @Test fun latePauseOfPreviousScreenIsIgnored() = assertEquals(listOf(s("x", 10_000, 60_000)),
        sessions(on("x", 10_000), on("x", 20_000, "Detail"), off("x", 20_100), off("x", 60_000, "Detail"), dark(60_100)))

    @Test fun screenOffEndsSessionAndReturningStartsAnother() = assertEquals(listOf(s("x", 10_000, 30_000), s("x", 41_000, 60_000)),
        sessions(on("x", 10_000), off("x", 30_000), dark(30_100), light(40_000), on("x", 41_000), off("x", 60_000)))

    // The four below are ways time went missing in 0.3.0.
    @Test fun floatingWindowDoesNotEndTheAppUnderneath() = assertEquals(listOf(s("claude", 10_000, 800_000), s("sidebar", 60_000, 65_000)),
        sessions(on("claude", 10_000), on("sidebar", 60_000), off("sidebar", 65_000), off("claude", 800_000)))
    @Test fun screenBlinkWithoutPauseKeepsCounting() = assertEquals(listOf(s("claude", 10_000, 60_000), s("claude", 70_000, 800_000)),
        sessions(on("claude", 10_000), dark(60_000), light(70_000), off("claude", 800_000)))
    @Test fun swappedCopiesOfOneScreenKeepCounting() = assertEquals(listOf(s("douyin", 10_000, 800_000)),
        sessions(on("douyin", 10_000), on("douyin", 60_000), off("douyin", 60_200), stop("douyin", 60_700), off("douyin", 800_000)))
    @Test fun relaunchedScreenIsNotEndedByTheOldStop() = assertEquals(listOf(s("douyin", 10_000, 800_000)),
        sessions(on("douyin", 10_000), off("douyin", 60_000), on("douyin", 60_200), stop("douyin", 60_700), off("douyin", 800_000)))

    @Test fun repeatedResumeStillEndsAtOnePause() = assertEquals(listOf(s("x", 10_000, 90_000)),
        sessions(on("x", 10_000), on("x", 50_000), off("x", 90_000)))
    @Test fun repeatedResumeJustBeforeLeavingStillEnds() = assertEquals(listOf(s("x", 10_000, 51_000), s("y", 51_300, 90_000)),
        sessions(on("x", 10_000), on("x", 50_000), off("x", 51_000), on("y", 51_300), stop("x", 51_900), off("y", 90_000)))
    @Test fun oldStopMayComeMuchLater() = assertEquals(listOf(s("douyin", 10_000, 800_000)),
        sessions(on("douyin", 10_000), off("douyin", 60_000), on("douyin", 60_200), stop("douyin", 70_000), off("douyin", 800_000)))
    @Test fun lostPauseEndsAtTheStop() = assertEquals(listOf(s("x", 10_000, 90_000)), sessions(on("x", 10_000), stop("x", 90_000)))
    @Test fun goingHomeEndsAnAppWhosePauseWasLost() = assertEquals(listOf(s("x", 10_000, 90_000)),
        sessions(on("x", 10_000), on("home", 90_000), off("home", 98_000)))
    @Test fun openingAnotherAppFromHomeEndsAnAppWhosePauseWasLost() = assertEquals(listOf(s("x", 10_000, 90_000), s("y", 91_510, 95_000)),
        sessions(on("x", 10_000), on("home", 90_000), off("home", 91_500), on("y", 91_510), off("y", 95_000)))
    // Seen on a vivo phone: the launcher flashes by and the app beneath is never paused.
    @Test fun launcherFlashDoesNotEndTheApp() = assertEquals(listOf(s("claude", 10_000, 800_000), s("y", 803_010, 850_000)),
        sessions(on("claude", 10_000), on("home", 60_000), off("home", 60_060), stop("home", 60_090), on("home", 105_000), off("home", 105_070),
            on("home", 799_000), off("claude", 800_000), stop("claude", 800_100), off("home", 803_000), on("y", 803_010), off("y", 850_000)))
    @Test fun lookingAtHomeAtTheEndOfTheRead() {
        val log = listOf(on("x", 10_000), on("home", 90_000))
        assertEquals(listOf(s("x", 10_000, 92_000)), UsageSessions.read(log, 92_000, "home").sessions.filter { it.packageName == "x" })
        assertEquals(listOf(s("x", 10_000, 90_000)), UsageSessions.read(log, 200_000, "home").sessions.filter { it.packageName == "x" })
    }
    @Test fun restartEndsEverything() = assertEquals(listOf(s("x", 10_000, 90_000)),
        sessions(on("x", 10_000), UsageMark(RESTART, 90_000)))
    @Test fun splitScreenCountsBoth() = assertEquals(listOf(s("x", 10_000, 90_000), s("y", 20_000, 80_000)),
        sessions(on("x", 10_000), on("y", 20_000), off("y", 80_000), off("x", 90_000)))

    @Test fun openSessionIsReportedSoFarAndReadAgainWhole() {
        val log = listOf(on("douyin", 10_000), off("douyin", 150_000))
        val first = UsageSessions.read(log.filter { it.at < 100_000 }, 100_000)
        assertEquals(listOf(s("douyin", 10_000, 100_000)), first.sessions)
        val second = UsageSessions.read(log.filter { it.at >= first.resumeFrom }, 200_000)
        assertEquals(listOf(s("douyin", 10_000, 150_000)), second.sessions)
    }
    @Test fun appLeftOpenInTheDarkIsReadAgainWhole() {
        val r = UsageSessions.read(listOf(on("x", 10_000), dark(60_000)), 100_000)
        assertEquals(listOf(s("x", 10_000, 60_000)), r.sessions)
        assertEquals(9_999, r.resumeFrom)
    }
    @Test fun strayPauseAtTheBoundaryIsIgnored() = assertEquals(emptyList<UsageSession>(), sessions(off("x", 5_000)))
}
