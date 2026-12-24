package dev.tristen.tunnel

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun usageStatusText(context: Context, link: UsageLink): String = when {
    !link.paired -> "还没有配对"
    !link.enabled -> "已经关上，什么都不送"
    !UsageSync.hasUsageAccess(context) -> "需要开启使用情况访问"
    link.lastSentAt == 0L -> "已配对，等第一次送出"
    System.currentTimeMillis() - link.lastSentAt < DateUtils.MINUTE_IN_MILLIS -> "刚刚送过"
    else -> "${DateUtils.getRelativeTimeSpanString(link.lastSentAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}送过"
}

@Composable internal fun UsageScreen(context: Context, statusRevision: Int, back: () -> Unit) {
    var link by remember(statusRevision) { mutableStateOf(UsageStore.get(context)) }
    val refresh = { link = UsageStore.get(context) }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 10.dp)) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(if (link.paired) "给${link.viewer}看" else "使用时长", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        if (link.paired) Paired(context, link, refresh) else Pairing(context, refresh)
    }
}

@Composable private fun Pairing(context: Context, refresh: () -> Unit) {
    var name by remember { mutableStateOf(Build.MODEL) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Text("配对以后，每个应用什么时候打开、用了多久，会每隔一阵送出去一次，从今天零点记起。", fontSize = 15.sp, lineHeight = 23.sp, color = Ink)
    Spacer(Modifier.height(8.dp))
    Text("只有应用名和时间。里面的聊天、内容、浏览记录，都不会读，也不会送。", fontSize = 15.sp, lineHeight = 23.sp, color = Moss)
    Spacer(Modifier.height(24.dp))
    OutlinedTextField(name, { name = it.take(40) }, label = { Text("这部手机叫什么") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(code, { code = it.take(40) }, label = { Text("配对码") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    error?.let { Spacer(Modifier.height(10.dp)); Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp) }
    Spacer(Modifier.height(20.dp))
    Button(enabled = !busy && name.isNotBlank() && code.isNotBlank(), modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp), onClick = {
        busy = true; error = null
        scope.launch {
            error = withContext(Dispatchers.IO) { UsageSync.pair(context, code, name.trim()).also { if (it == null) UsageSync.run(context) } }
            UsageSync.schedule(context)
            busy = false
            refresh()
        }
    }) { Text(if (busy) "正在配对…" else "配对", fontSize = 17.sp) }
}

@Composable private fun Paired(context: Context, link: UsageLink, refresh: () -> Unit) {
    val apps = remember { installedLaunchableApps(context) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmTrace by remember { mutableStateOf(false) }
    var traceNote by remember { mutableStateOf<String?>(null) }
    var confirmUnpair by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val access = UsageSync.hasUsageAccess(context)
    val filtered = remember(apps, query) { if (query.isBlank()) apps else apps.filter { it.label.contains(query, true) || it.packageName.contains(query, true) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Mist).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("让${link.viewer}看见使用时长", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Text("${link.deviceName} · ${usageStatusText(context, link)}", fontSize = 13.sp, color = Moss)
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(link.enabled, { UsageStore.setEnabled(context, it); UsageSync.schedule(context); message = null; refresh() })
                }
                if (link.enabled) {
                    Spacer(Modifier.height(12.dp))
                    if (!access) Button(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, shape = RoundedCornerShape(16.dp)) { Text("去开启使用情况访问") }
                    else OutlinedButton(enabled = !busy, shape = RoundedCornerShape(16.dp), onClick = {
                        busy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { UsageSync.run(context) }
                            message = if (result == UsageSync.Result.FAILED) "没送出去，过一会儿会自己再试" else null
                            busy = false; refresh()
                        }
                    }) { Text(if (busy) "正在送…" else "现在送一次") }
                }
                if (link.enabled && access) {
                    TextButton(enabled = !busy, contentPadding = PaddingValues(0.dp), onClick = { confirmTrace = true }) { Text("时间对不上？送一份原始流水") }
                    traceNote?.let { Text(it, fontSize = 13.sp, color = Moss) }
                }
                message?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.height(20.dp))
            Text("哪些应用给看", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("关掉的应用不会送出去，再打开时从那一刻重新记。", fontSize = 13.sp, color = Moss)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(query, { query = it }, leadingIcon = { Icon(Icons.Filled.Search, "搜索") }, placeholder = { Text("搜索应用") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
        }
        items(filtered, key = { it.packageName }) { app ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(app.label, Modifier.weight(1f), fontWeight = FontWeight.Medium, color = Ink)
                Switch(app.packageName !in link.hidden, { UsageStore.setHidden(context, app.packageName, !it); refresh() })
            }
        }
        item { TextButton(onClick = { confirmUnpair = true }) { Text("解除这部手机的配对") } }
    }
    if (confirmTrace) AlertDialog(
        onDismissRequest = { confirmTrace = false },
        title = { Text("送一份原始流水？") },
        text = { Text("把手机自己记下的最近一天打开、离开应用和亮屏熄屏的时刻，原样送给${link.viewer}查漏记，桌面和系统界面也算在内。不含任何内容，关掉的应用不送。只送这一次。") },
        confirmButton = { TextButton(onClick = {
            confirmTrace = false; busy = true; traceNote = "正在送…"
            scope.launch {
                val result = withContext(Dispatchers.IO) { UsageSync.sendTrace(context) }
                traceNote = if (result == UsageSync.Result.SENT) "流水送到了" else "没送出去，等一下再点一次"
                busy = false
            }
        }) { Text("送") } },
        dismissButton = { TextButton(onClick = { confirmTrace = false }) { Text("先不送") } }
    )
    if (confirmUnpair) AlertDialog(
        onDismissRequest = { confirmUnpair = false },
        title = { Text("解除配对？") },
        text = { Text("以后不再送出任何记录。想再打开，需要一个新的配对码。") },
        confirmButton = { TextButton(onClick = { confirmUnpair = false; UsageStore.unpair(context); UsageSync.schedule(context); refresh() }) { Text("解除") } },
        dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text("先留着") } }
    )
}
