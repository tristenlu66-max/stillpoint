package dev.tristen.tunnel

import android.app.AppOpsManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.UsageEvents
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Sends which app was open, from when to when. Nothing else is read or sent.
 * The token held by this phone can only add records; the server has no way to read them back.
 */
object UsageSync {
    enum class Result { SENT, OFF, NO_PERMISSION, UNPAIRED, FAILED }

    private const val JOB_ID = 77
    private const val PERIOD = 30 * 60_000L
    private const val NUDGE_GAP = 15 * 60_000L
    private const val CHUNK = 500
    private const val MAX_LOOKBACK = 7 * 86_400_000L
    private const val TRACE_LENGTH = 86_400_000L
    private const val MAX_TRACE = 12_000
    /** Configuration changes, shortcuts, standby buckets and notifications say nothing about what was open. */
    private val NOT_TRACED = setOf(UsageEvents.Event.CONFIGURATION_CHANGE, UsageEvents.Event.SHORTCUT_INVOCATION, 10, 11, 12)
    @Volatile private var lastNudge = 0L

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        val link = UsageStore.get(context)
        if (!link.paired || !link.enabled) { jobs.cancel(JOB_ID); return }
        if (jobs.getPendingJob(JOB_ID) != null) return
        jobs.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, UsageJobService::class.java))
            .setPeriodic(PERIOD).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }

    /** Some phones put off scheduled jobs for hours, so a running 守一 also checks now and then. */
    fun nudge(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (lastNudge != 0L && now - lastNudge < NUDGE_GAP) return
        lastNudge = now
        val app = context.applicationContext
        val link = UsageStore.get(app)
        if (link.paired && link.enabled) thread(name = "usage-sync") { run(app) }
    }

    /** Blocking. Call off the main thread. */
    @Synchronized fun run(context: Context): Result = runCatching {
        UsageStore.upgradeRules(context)
        val link = UsageStore.get(context)
        val token = link.token ?: return Result.UNPAIRED
        if (!link.enabled) return Result.OFF
        if (!hasUsageAccess(context)) return Result.NO_PERMISSION
        val epoch = UsageStore.epoch(context)
        val now = System.currentTimeMillis()
        val from = UsageStore.cursor(context).coerceIn(now - MAX_LOOKBACK, now)
        val home = context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val reading = UsageSessions.read(marks(context, from, now), now, home)
        val labels = HashMap<String, String?>()
        val rows = reading.sessions.mapNotNull { session ->
            val pkg = session.packageName
            if (pkg == context.packageName || pkg == home || pkg in link.hidden) return@mapNotNull null
            val label = labels.getOrPut(pkg) { labelOf(context, pkg) } ?: return@mapNotNull null
            val start = maxOf(session.start, UsageStore.visibleFrom(context, pkg))
            if (start >= session.end) return@mapNotNull null
            JSONObject().put("package", pkg).put("label", label).put("start", start).put("end", session.end)
        }
        val totals = systemTotals(context, now).mapNotNull { (pkg, stat) ->
            if (pkg == context.packageName || pkg == home || pkg in link.hidden) return@mapNotNull null
            labels.getOrPut(pkg) { labelOf(context, pkg) } ?: return@mapNotNull null
            JSONObject().put("package", pkg).put("from", stat.firstTimeStamp).put("ms", stat.totalTimeInForeground)
        }
        // Even an empty round is sent, so a quiet phone and a dead one do not look alike.
        for (chunk in rows.chunked(CHUNK).ifEmpty { listOf(emptyList()) }) {
            if (UsageStore.epoch(context) != epoch) return Result.OFF
            val (status, _) = post(JSONObject().put("version", version(context)).put("sessions", JSONArray(chunk)).put("totals", JSONArray(totals)), token)
            if (status == 401) { if (UsageStore.epoch(context) == epoch) UsageStore.unpair(context); return Result.UNPAIRED }
            if (status != 200) return Result.FAILED
        }
        UsageStore.markSent(context, epoch, reading.resumeFrom)
        Result.SENT
    }.getOrDefault(Result.FAILED)

    /**
     * Blocking, and only ever started by a tap. Sends the last day of Android's own log as it stands,
     * to find out why time went missing: when, what kind of event, which app, and which of its screens
     * by number. Screen names stay here, since some of them say what was being looked at.
     */
    @Synchronized fun sendTrace(context: Context): Result = runCatching {
        UsageStore.upgradeRules(context)
        val link = UsageStore.get(context)
        val token = link.token ?: return Result.UNPAIRED
        if (!link.enabled) return Result.OFF
        if (!hasUsageAccess(context)) return Result.NO_PERMISSION
        val epoch = UsageStore.epoch(context)
        val now = System.currentTimeMillis()
        val from = maxOf(now - TRACE_LENGTH, UsageStore.shareableFrom(context))
        val log = context.getSystemService(UsageStatsManager::class.java).queryEvents(from, now) ?: return Result.FAILED
        val event = UsageEvents.Event()
        val packages = LinkedHashMap<String, Int>()
        val screens = HashMap<String, Int>()
        val rows = ArrayDeque<JSONArray>()
        while (log.hasNextEvent()) {
            log.getNextEvent(event)
            val pkg = event.packageName ?: ""
            if (event.eventType in NOT_TRACED || pkg in link.hidden || event.timeStamp < UsageStore.visibleFrom(context, pkg)) continue
            val screen = event.className?.let { screens.getOrPut("$pkg/$it") { screens.size + 1 } } ?: 0
            rows += JSONArray().put(event.timeStamp).put(event.eventType).put(packages.getOrPut(pkg) { packages.size }).put(screen)
            if (rows.size > MAX_TRACE) rows.removeFirst()
        }
        if (UsageStore.epoch(context) != epoch) return Result.OFF
        val body = JSONObject().put("action", "trace").put("from", from).put("packages", JSONArray(packages.keys)).put("events", JSONArray(rows))
        if (post(body, token).first == 200) Result.SENT else Result.FAILED
    }.getOrDefault(Result.FAILED)

    /** Blocking. Returns null on success, otherwise what to tell the user. */
    fun pair(context: Context, code: String, deviceName: String): String? = runCatching {
        val body = JSONObject().put("action", "pair").put("code", code).put("name", deviceName)
            .put("model", "${Build.MANUFACTURER} ${Build.MODEL}").put("version", version(context))
        val (status, answer) = post(body, null)
        when (status) {
            200 -> JSONObject(answer).let { UsageStore.pair(context, it.getString("token"), it.optString("viewer", "TA"), deviceName); null }
            403 -> "这个配对码不对，或者已经用过、过期了"
            else -> "没连上，等一下再试（$status）"
        }
    }.getOrElse { "没连上网，等一下再试" }

    private fun version(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

    /** Only apps with an icon on the home screen count; permission dialogs and the like do not. */
    private fun labelOf(context: Context, pkg: String): String? = runCatching {
        val pm = context.packageManager
        if (pm.getLaunchIntentForPackage(pkg) == null) null else pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    /**
     * Android's own count for today, sent alongside so the two can be compared. It cannot be cut
     * at a moment, so it is left out for any day on which the app or the whole feature was off.
     */
    private fun systemTotals(context: Context, now: Long): Map<String, UsageStats> {
        val midnight = UsageStore.startOfToday()
        if (UsageStore.enabledAt(context) >= midnight) return emptyMap()
        return context.getSystemService(UsageStatsManager::class.java)
            .queryUsageStats(UsageStatsManager.INTERVAL_DAILY, midnight, now).orEmpty()
            .filter { it.totalTimeInForeground > 0 && it.lastTimeUsed >= midnight && UsageStore.visibleFrom(context, it.packageName) < midnight }
            .groupBy { it.packageName }.mapValues { (_, stats) -> stats.maxBy { it.firstTimeStamp } }
    }

    private fun marks(context: Context, from: Long, to: Long): List<UsageMark> {
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(from, to) ?: return emptyList()
        val event = UsageEvents.Event()
        val marks = mutableListOf<UsageMark>()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            // On older versions the same two numbers are called MOVE_TO_FOREGROUND / MOVE_TO_BACKGROUND.
            val kind = when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageMark.Kind.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED -> UsageMark.Kind.PAUSED
                UsageEvents.Event.ACTIVITY_STOPPED -> UsageMark.Kind.STOPPED
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageMark.Kind.SCREEN_OFF
                UsageEvents.Event.SCREEN_INTERACTIVE -> UsageMark.Kind.SCREEN_ON
                UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> UsageMark.Kind.RESTART
                else -> null
            } ?: continue
            marks += UsageMark(kind, event.timeStamp, event.packageName ?: "", event.className ?: "")
        }
        return marks
    }

    private fun post(body: JSONObject, token: String?): Pair<Int, String> {
        val connection = URL(BuildConfig.USAGE_ENDPOINT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000; connection.readTimeout = 20_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            if (token != null) connection.setRequestProperty("X-Phone-Token", token)
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            return status to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally { connection.disconnect() }
    }
}

class UsageJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "usage-job") { UsageSync.run(applicationContext); jobFinished(params, false) }
        return true
    }
    // Anything unsent is still in Android's own log; the next round picks it up.
    override fun onStopJob(params: JobParameters) = false
}
