package dev.tristen.tunnel

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate
import java.time.ZoneId

data class UsageLink(
    val token: String?, val viewer: String, val deviceName: String, val enabled: Boolean,
    val hidden: Set<String>, val lastSentAt: Long
) { val paired get() = token != null }

/** Lives in its own file, which the backup rules exclude: the token belongs to this phone only. */
object UsageStore {
    private const val PREFS = "usage_link"
    private const val TOKEN = "token"
    private const val VIEWER = "viewer"
    private const val DEVICE = "device"
    private const val ENABLED = "enabled"
    private const val HIDDEN = "hidden"
    private const val CURSOR = "cursor"
    private const val LAST_SENT = "last_sent"
    private const val EPOCH = "epoch"
    private const val ENABLED_AT = "enabled_at"
    private const val RULES = "rules"
    private const val CURRENT_RULES = 3
    private const val LINKED_FROM = "linked_from"
    private const val VISIBLE_FROM = "visible_from:"

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun get(context: Context): UsageLink = prefs(context).let {
        UsageLink(it.getString(TOKEN, null), it.getString(VIEWER, null) ?: "TA", it.getString(DEVICE, null) ?: "",
            it.getBoolean(ENABLED, false), it.getStringSet(HIDDEN, null)?.toSet() ?: emptySet(), it.getLong(LAST_SENT, 0))
    }
    fun cursor(context: Context) = prefs(context).getLong(CURSOR, System.currentTimeMillis())
    fun visibleFrom(context: Context, packageName: String) = prefs(context).getLong(VISIBLE_FROM + packageName, 0)
    /** Changes whenever the switch or the pairing changes, so a sync already in flight cannot undo it. */
    fun epoch(context: Context) = prefs(context).getInt(EPOCH, 0)

    fun startOfToday(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    /** Time before this must not leave the phone, except on the day of pairing, which counts from midnight. */
    fun enabledAt(context: Context) = prefs(context).getLong(ENABLED_AT, 0)

    /** Nothing before this may be sent: midnight of the pairing day, or the last time the switch was turned on. */
    fun shareableFrom(context: Context) = maxOf(enabledAt(context), prefs(context).getLong(LINKED_FROM, startOfToday()))

    /**
     * Earlier versions missed time. Read again from as far back as may be shared. Before rules 2
     * nothing recorded when the switch was turned back on, so then only if it was never touched.
     */
    @Synchronized fun upgradeRules(context: Context) {
        val p = prefs(context)
        if (p.getString(TOKEN, null) == null) return
        if (!p.contains(LINKED_FROM)) p.edit().putLong(LINKED_FROM, startOfToday()).apply()
        val rules = p.getInt(RULES, 1)
        if (rules >= CURRENT_RULES) return
        val edit = p.edit().putInt(RULES, CURRENT_RULES)
        if (rules >= 2 || epoch(context) == 1) edit.putLong(CURSOR, minOf(cursor(context), shareableFrom(context)))
        else edit.putLong(ENABLED_AT, System.currentTimeMillis())
        edit.apply()
    }

    @Synchronized fun pair(context: Context, token: String, viewer: String, deviceName: String) {
        val epoch = epoch(context)
        prefs(context).edit().clear().putString(TOKEN, token).putString(VIEWER, viewer).putString(DEVICE, deviceName)
            .putBoolean(ENABLED, true).putLong(CURSOR, startOfToday()).putLong(LINKED_FROM, startOfToday()).putInt(EPOCH, epoch + 1).putInt(RULES, CURRENT_RULES).apply()
    }
    @Synchronized fun unpair(context: Context) {
        val epoch = epoch(context)
        prefs(context).edit().clear().putInt(EPOCH, epoch + 1).apply()
    }
    /** Turning it back on starts from now. The time it was off is never sent. */
    @Synchronized fun setEnabled(context: Context, enabled: Boolean) {
        val edit = prefs(context).edit().putBoolean(ENABLED, enabled).putInt(EPOCH, epoch(context) + 1)
        if (enabled) edit.putLong(CURSOR, System.currentTimeMillis()).putLong(ENABLED_AT, System.currentTimeMillis())
        edit.apply()
    }
    @Synchronized fun setHidden(context: Context, packageName: String, hide: Boolean) {
        val hidden = get(context).hidden
        val edit = prefs(context).edit().putStringSet(HIDDEN, if (hide) hidden + packageName else hidden - packageName)
        if (!hide) edit.putLong(VISIBLE_FROM + packageName, System.currentTimeMillis())
        edit.apply()
    }
    @Synchronized fun markSent(context: Context, epoch: Int, cursor: Long) {
        if (epoch != epoch(context)) return
        prefs(context).edit().putLong(CURSOR, cursor).putLong(LAST_SENT, System.currentTimeMillis()).apply()
    }
}
