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

    @Synchronized fun pair(context: Context, token: String, viewer: String, deviceName: String) {
        val today = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val epoch = epoch(context)
        prefs(context).edit().clear().putString(TOKEN, token).putString(VIEWER, viewer).putString(DEVICE, deviceName)
            .putBoolean(ENABLED, true).putLong(CURSOR, today).putInt(EPOCH, epoch + 1).apply()
    }
    @Synchronized fun unpair(context: Context) {
        val epoch = epoch(context)
        prefs(context).edit().clear().putInt(EPOCH, epoch + 1).apply()
    }
    /** Turning it back on starts from now. The time it was off is never sent. */
    @Synchronized fun setEnabled(context: Context, enabled: Boolean) {
        val edit = prefs(context).edit().putBoolean(ENABLED, enabled).putInt(EPOCH, epoch(context) + 1)
        if (enabled) edit.putLong(CURSOR, System.currentTimeMillis())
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
