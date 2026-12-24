package dev.tristen.tunnel

/** One line of Android's usage log, reduced to what we need. */
data class UsageMark(val kind: Kind, val at: Long, val packageName: String = "", val className: String = "") {
    enum class Kind { RESUMED, PAUSED, STOPPED, SCREEN_OFF, SCREEN_ON, RESTART }
}

data class UsageSession(val packageName: String, val start: Long, val end: Long)

/** [resumeFrom] is where the next read must begin so an unfinished session is seen whole. */
data class UsageReading(val sessions: List<UsageSession>, val resumeFrom: Long)

/**
 * An app is in use while any of its screens is resumed and the display is on. Each app is
 * followed on its own: a floating window, a side bar or split screen resumes a second app
 * without pausing the first, and Android then logs nothing when the first is alone again.
 */
object UsageSessions {
    /** Moving between two screens of one app pauses it briefly; that is still one sitting. */
    private const val MERGE_GAP = 3_000L
    private const val MIN_LENGTH = 1_000L
    /** Re-read a little so an event that lands on the boundary is not lost. */
    private const val OVERLAP = 5_000L
    /** Two copies of one screen can swap so that the old one pauses just after the new one resumes. */
    private const val SWAP_WINDOW = 2_000L
    /** A screen that has been "open" longer than this lost its closing event. */
    private const val MAX_OPEN = 86_400_000L

    /**
     * A finger brushing the bottom edge resumes the launcher for a blink while the app beneath
     * stays resumed, and nothing is logged when it goes away. Longer than this is a real visit home.
     */
    private const val HOME_STAY = 5_000L
    /** Another app opening this soon after the launcher closes was started from it. */
    private const val LAUNCH_GAP = 1_000L

    private class Screen(val since: Long) { var doubledAt: Long? = null; var doubtfulPause: Long? = null }
    private class App {
        val screens = HashMap<String, Screen>()
        /** Screens that have paused and not yet stopped; the stop to come is the old copy's. */
        val stopsDue = HashSet<String>()
        var openedAt: Long? = null
        val spans = mutableListOf<LongArray>()
    }

    /** [home] is the launcher: once it has really been in front, whatever was open before it has been left. */
    fun read(marks: List<UsageMark>, now: Long, home: String? = null): UsageReading {
        val apps = LinkedHashMap<String, App>()
        var screenOn = true
        var homeSince: Long? = null
        var homeLeft: Long? = null

        fun open(app: App, at: Long) { if (screenOn && app.screens.isNotEmpty() && app.openedAt == null) app.openedAt = at }
        fun close(app: App, at: Long) {
            val from = app.openedAt ?: return
            app.openedAt = null
            val last = app.spans.lastOrNull()
            if (last != null && from - last[1] <= MERGE_GAP) last[1] = at else app.spans += longArrayOf(from, at)
        }
        /** Apps opened before [since] whose closing event never came: they ended when the launcher appeared. */
        fun leaveFor(since: Long, opening: String? = null) = apps.forEach { (name, app) ->
            if (name == home || name == opening || app.screens.isEmpty() || app.screens.values.any { it.since >= since }) return@forEach
            app.screens.clear()
            close(app, since)
            app.spans.removeAll { it[0] >= since }
            app.spans.lastOrNull()?.let { it[1] = minOf(it[1], since) }
        }

        for (mark in marks) {
            val at = mark.at
            when (mark.kind) {
                UsageMark.Kind.RESUMED -> {
                    if (!screenOn) { screenOn = true; apps.values.forEach { open(it, at) } }
                    if (mark.packageName == home) { homeSince = at; homeLeft = null }
                    else homeSince?.let { since ->
                        if (homeLeft?.let { at - it > LAUNCH_GAP } != true) leaveFor(since, opening = mark.packageName)
                    }
                    for ((name, other) in apps) if (name != mark.packageName) {
                        val left = other.screens.filterValues { screen -> screen.doubtfulPause?.let { at - it <= SWAP_WINDOW } == true }
                        if (left.isEmpty()) continue
                        other.screens.keys.removeAll(left.keys)
                        if (other.screens.isEmpty()) close(other, left.values.maxOf { it.doubtfulPause!! })
                    }
                    val app = apps.getOrPut(mark.packageName) { App() }
                    val screen = app.screens[mark.className]
                    if (screen != null) screen.doubledAt = at else app.screens[mark.className] = Screen(at)
                    open(app, at)
                }
                UsageMark.Kind.PAUSED, UsageMark.Kind.STOPPED -> {
                    if (mark.packageName == home && mark.kind == UsageMark.Kind.PAUSED) homeSince?.let { since ->
                        if (homeLeft == null) homeLeft = at
                        if (at - since > HOME_STAY) leaveFor(since)
                    }
                    val app = apps[mark.packageName] ?: continue
                    if (mark.kind == UsageMark.Kind.PAUSED) app.stopsDue += mark.className
                    else if (app.stopsDue.remove(mark.className)) continue
                    val screen = app.screens[mark.className] ?: continue
                    val doubled = screen.doubledAt
                    if (doubled != null && at - doubled <= SWAP_WINDOW) {
                        // Most likely the old copy's pause. If another app opens right away, it was the real one.
                        screen.doubledAt = null; screen.doubtfulPause = at
                        continue
                    }
                    app.screens.remove(mark.className)
                    if (app.screens.isEmpty()) close(app, at)
                }
                UsageMark.Kind.SCREEN_OFF -> { apps.values.forEach { close(it, at) }; screenOn = false }
                UsageMark.Kind.SCREEN_ON -> if (!screenOn) { screenOn = true; apps.values.forEach { open(it, at) } }
                UsageMark.Kind.RESTART -> { apps.values.forEach { close(it, at); it.screens.clear() }; screenOn = true; homeSince = null; homeLeft = null }
            }
        }

        homeSince?.let { if (homeLeft == null && now - it > HOME_STAY) leaveFor(it) }

        var resumeFrom = now - OVERLAP
        for (app in apps.values) {
            app.screens.values.map { it.since }.filter { now - it < MAX_OPEN }.minOrNull()?.let { resumeFrom = minOf(resumeFrom, it - 1) }
            if (app.screens.values.any { now - it.since < MAX_OPEN }) close(app, now) else app.openedAt = null
        }
        val sessions = apps.flatMap { (name, app) -> app.spans.filter { it[1] - it[0] >= MIN_LENGTH }.map { UsageSession(name, it[0], it[1]) } }
        return UsageReading(sessions.sortedBy { it.start }, resumeFrom)
    }
}
