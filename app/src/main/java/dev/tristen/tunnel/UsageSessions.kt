package dev.tristen.tunnel

/** One line of Android's usage log, reduced to what we need. */
data class UsageMark(val kind: Kind, val at: Long, val packageName: String = "", val className: String = "") {
    enum class Kind { RESUMED, PAUSED, SCREEN_OFF }
}

data class UsageSession(val packageName: String, val start: Long, val end: Long)

/** [resumeFrom] is where the next read must begin so an unfinished session is seen whole. */
data class UsageReading(val sessions: List<UsageSession>, val resumeFrom: Long)

object UsageSessions {
    /** Moving between two screens of one app pauses it briefly; that is still one sitting. */
    private const val MERGE_GAP = 3_000L
    private const val MIN_LENGTH = 1_000L
    /** Re-read a little so a pause that lands on the boundary is not lost. */
    private const val OVERLAP = 5_000L

    fun read(marks: List<UsageMark>, now: Long): UsageReading {
        val done = mutableListOf<UsageSession>()
        var pkg: String? = null
        var cls = ""
        var start = 0L
        var pausedAt: Long? = null

        fun close(at: Long) {
            val name = pkg ?: return
            val end = pausedAt ?: at
            if (end - start >= MIN_LENGTH) done += UsageSession(name, start, end)
            pkg = null; pausedAt = null
        }

        for (mark in marks) when (mark.kind) {
            UsageMark.Kind.RESUMED -> {
                val gap = pausedAt?.let { mark.at - it } ?: 0L
                if (mark.packageName != pkg || gap > MERGE_GAP) {
                    close(mark.at)
                    pkg = mark.packageName; start = mark.at
                }
                pausedAt = null
                cls = mark.className
            }
            // A late pause from the previous screen must not end the current one.
            UsageMark.Kind.PAUSED -> if (mark.packageName == pkg && mark.className == cls && pausedAt == null) pausedAt = mark.at
            UsageMark.Kind.SCREEN_OFF -> close(mark.at)
        }

        val stillOpen = pkg != null && pausedAt == null
        val openStart = start
        close(now)
        return UsageReading(done, if (stillOpen) openStart else now - OVERLAP)
    }
}
