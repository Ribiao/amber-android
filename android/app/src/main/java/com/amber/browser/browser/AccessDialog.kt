package com.amber.browser.browser

import android.os.SystemClock
import android.webkit.CookieManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.webkit.ProfileStore
import com.amber.browser.R
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import kotlinx.coroutines.*

// Never persist scanned tokens, screenshots or pending confirmations in a
// saved-state bundle. Returning from the album only starts a review.
private sealed class AccessPage(val title: String) {
    data object Reading : AccessPage("识别当前页")
    data object Home : AccessPage("扫码与设备")
    data object Test : AccessPage("测试连接")
    data object Devices : AccessPage("管理与分享")
    class LocalLogin(val origin: String) : AccessPage("本机登录")
    class Review(val code: AccessCode, val fromPage: Boolean, val preview: RequestPreview? = null) : AccessPage("验证请求")
    class Result(val origin: String, val label: String, val note: String, val paired: Boolean = false) : AccessPage("验证结果")
    class Share(val image: ImageBitmap, val deadline: Long) : AccessPage("分享服务器")
    class Confirm(val label: String, val note: String, val button: String,
                  val danger: Boolean = true, val accept: () -> Unit) : AccessPage("确认操作")
}

@Composable
private fun secondsLeft(deadline: Long): Int {
    var now by remember(deadline) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(deadline) {
        while (now < deadline) { delay(500); now = SystemClock.elapsedRealtime() }
    }
    return ((deadline - now + 999) / 1000).toInt().coerceAtLeast(0)
}

private fun duration(seconds: Int) = "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')

@Composable
internal fun AccessDialog(profile: String?, source: PageScan?,
                          close: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val access = remember { DeviceAccess(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var origins by remember { mutableStateOf(access.origins()) }
    var page by remember { mutableStateOf<AccessPage>(if (source == null) AccessPage.Home else AccessPage.Reading) }
    var server by remember { mutableStateOf(origins.singleOrNull().orEmpty()) }
    var selected by remember { mutableStateOf("") }
    var data by remember { mutableStateOf<AccessState?>(null) }
    var error by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }

    fun go(next: AccessPage) { page = next; error = "" }
    fun home() {
        if (source != null) return close()
        origins = access.origins()
        data = null
        selected = ""
        go(AccessPage.Home)
    }
    fun runTask(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = accessFailure(e) }
            finally { busy = false }
        }
    }
    fun manage(op: String = "list", target: String = "") {
        val origin = selected
        go(AccessPage.Devices)
        data = null
        runTask {
            data = withContext(Dispatchers.IO) {
                if (op != "list") access.action(origin, op, target)
                AccessState(access.action(origin, "list"), access.id(origin))
            }
        }
    }
    fun back() {
        if (busy) return
        when (page) {
            AccessPage.Reading, AccessPage.Home -> close()
            is AccessPage.Confirm -> go(AccessPage.Devices)
            is AccessPage.Share -> manage()
            else -> home()
        }
    }
    fun unchanged(): Boolean {
        if (source?.isCurrent() == true) return true
        go(AccessPage.Reading)
        error = "网页已变化，请返回当前页重新识别。"
        return false
    }
    fun enter(origin: String, sameTab: Boolean = false) = runTask {
        if (sameTab && !unchanged()) return@runTask
        val cookie = withContext(Dispatchers.IO) { access.action(origin, "open").getString("cookie") }
        require(cookie.startsWith("__Host-amber="))
        val jar = if (profile != null && separateProfiles()) ProfileStore.getInstance()
            .getOrCreateProfile(profile).cookieManager else CookieManager.getInstance()
        if (sameTab && !unchanged()) return@runTask
        val saved = CompletableDeferred<Boolean>()
        jar.setCookie(origin + "/", cookie) { saved.complete(it) }
        check(withTimeoutOrNull(10000) { saved.await() } == true)
        if (!sameTab) open(origin + "/")
        else if (unchanged()) {
            requireNotNull(source).openWorkspace(origin)
            close()
        }
    }
    suspend fun review(code: AccessCode, fromPage: Boolean = false) {
        if (fromPage) {
            if (!unchanged()) return
            // Pairing images may be hosted on another trusted file server.
            // A login or management request must match the page's HTTPS origin.
            if (code.digits != null && source?.origin != code.origin) {
                go(AccessPage.Reading)
                error = "二维码的服务器与当前网址不一致。请在对应的 Amber 服务器页面操作。"
                return
            }
            if (code.digits != null && code.action.isEmpty() && code.origin in origins) {
                // A displayed login QR could belong to a different browser.
                // Only open a session locally. Never sign that browser's ticket.
                go(AccessPage.LocalLogin(code.origin))
                return
            }
        }
        server = code.origin
        go(AccessPage.Review(code, fromPage))
        if (code.digits == null || code.origin !in origins) return
        val start = SystemClock.elapsedRealtime()
        val result = withContext(Dispatchers.IO) { access.action(code.origin, "preview", code.target) }
        if (!fromPage || unchanged()) go(AccessPage.Review(code, fromPage, RequestPreview(result, start)))
    }
    LaunchedEffect(source) {
        if (source == null) return@LaunchedEffect
        runTask {
            val code = source.read()
            if (!unchanged()) return@runTask
            if (code == null) error = "当前页没有识别到 Amber 二维码。请让二维码完整显示后重试。"
            else review(code, fromPage = true)
        }
    }
    if (page == AccessPage.Reading) {
        if (error.isNotEmpty()) {
            AlertDialog(onDismissRequest = close,
                title = { Text("识别当前页") }, text = { Text(error) },
                confirmButton = { TextButton(onClick = close) { Text("返回网页") } })
        } else {
            // Leave the source visible while decoding. Avoid flashing the device screen.
            BackHandler(onBack = close)
            Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Transparent) {
                Box { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
        }
        return
    }
    fun submit(item: AccessPage.Review, decline: Boolean) = runTask {
        if (item.fromPage && !unchanged()) return@runTask
        val code = item.code
        check(!item.fromPage || code.digits == null || code.action.isNotEmpty())
        val pair = code.digits == null
        withContext(Dispatchers.IO) {
            if (pair) { check(!decline); access.pair(code) }
            else access.action(code.origin, when {
                decline -> "decline"
                code.action.isEmpty() -> "approve"
                else -> "confirm"
            }, code.target)
        }
        if (item.fromPage && !pair) {
            close()
            return@runTask
        }
        go(when {
            pair -> AccessPage.Result(code.origin, "手机已绑定", "以后可以从「扫码与设备」直接打开此工作区。", true)
            decline -> AccessPage.Result(code.origin, "已拒绝请求", "网页不会获得本次授权。")
            code.action.isEmpty() -> AccessPage.Result(code.origin, "登录已确认", "请返回浏览器。需要结束访问时，可在「管理与分享」中退出该浏览器。")
            else -> AccessPage.Result(code.origin, "操作已批准", "请返回发起请求的网页查看结果。")
        })
    }
    fun share() = runTask {
        val start = SystemClock.elapsedRealtime()
        val image = withContext(Dispatchers.IO) {
            val qr = access.action(selected, "invite").getString("qr")
            val code = requireNotNull(AccessCode.parse(qr))
            check(code.origin == selected && code.digits == null)
            BarcodeEncoder().encodeBitmap(qr, BarcodeFormat.QR_CODE, 680, 680).asImageBitmap()
        }
        go(AccessPage.Share(image, start + 300000))
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runTask {
            val code = withContext(Dispatchers.IO) {
                try {
                    if (uri.scheme != "content") null else context.contentResolver.openInputStream(uri)?.use(::decodeAccessImage)
                } catch (_: java.io.IOException) { null }
                  catch (_: SecurityException) { null }
            }
            if (code == null) error = "没有识别到 Amber 二维码，请选择清晰、完整的截图。" else review(code)
        }
    }
    if (scanning) {
        AccessScanner(onClose = { scanning = false }, album = {
            scanning = false
            picker.launch("image/*")
        }) { code ->
            if (scanning) {
                scanning = false
                runTask { review(code) }
            }
        }
        return
    }
    AccessScaffold(page, busy, error, ::back, close) {
        when (val current = page) {
            AccessPage.Reading -> Unit
            AccessPage.Home -> AccessHome(origins, !busy,
                scan = { scanning = true }, album = { picker.launch("image/*") },
                test = { testResult = ""; go(AccessPage.Test) }, enter = { enter(it) },
                manage = { selected = it; manage() })
            AccessPage.Test -> {
                OutlinedTextField(value = server, singleLine = true, enabled = !busy,
                    onValueChange = { server = it; error = ""; testResult = "" }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("服务器域名") }, placeholder = { Text("server.example.com") })
                AccessNote("使用扫码绑定的网络访问 HTTPS 首页，不发送配对码。")
                AccessButton(if (busy) "正在连接…" else "测试连接", !busy && server.isNotBlank()) {
                    val input = server
                    checkOrigin(input)?.let { server = it }
                    runTask { testResult = withContext(Dispatchers.IO) { checkAccess(context, input) } }
                }
                if (testResult.isNotEmpty()) Text(testResult)
            }
            AccessPage.Devices -> {
                ServerTitle(selected)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(onClick = {
                        go(AccessPage.Confirm("分享服务器", "对方绑定后，可长期操作终端和文件。请只向可信的人展示二维码。新码会替换旧码。",
                            "生成配对码", false, ::share))
                    }, enabled = !busy && data != null, modifier = Modifier.weight(1f)) { Text("分享服务器") }
                    TextButton(onClick = { manage() }, enabled = !busy) { Text("刷新") }
                }
                data?.let {
                    DeviceList(it, !busy, remove = { id, name, self, last ->
                        val warning = if (last) "这是最后一台手机，解绑后需在服务器上重新配对。" else ""
                        go(AccessPage.Confirm(if (self) "解绑本机？" else "移除这台手机？",
                            "$name 授权的浏览器将全部退出。$warning", if (self) "解绑本机" else "移除手机") {
                            if (!self) manage("remove", id) else runTask {
                                withContext(Dispatchers.IO) {
                                    access.action(selected, "remove", id)
                                    access.forget(selected)
                                }
                                home()
                            }
                        })
                    }, kick = { id, client ->
                        go(AccessPage.Confirm("退出此浏览器？", "$client 需要重新登录才能访问工作区。",
                            "退出浏览器") { manage("kick", id) })
                    }, all = {
                        go(AccessPage.Confirm("退出所有浏览器？", "所有网页会话将立即失效，手机仍保持绑定。",
                            "全部退出") { manage("all") })
                    })
                }
                if (!busy && data == null) TextButton(onClick = {
                    go(AccessPage.Confirm("忘记此服务器？", "只删除本机密钥。请另行在服务器移除旧设备。", "忘记服务器") {
                        runTask { withContext(Dispatchers.IO) { access.forget(selected) }; home() }
                    })
                }) { Text("忘记此服务器") }
            }
            is AccessPage.Confirm -> {
                AccessSummary(current.label, selected, current.note, danger = current.danger)
                AccessButton(current.button, !busy, current.danger, current.accept)
                TextButton(onClick = ::back, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            }
            is AccessPage.LocalLogin -> {
                AccessSummary("登录当前页？", current.origin, "使用本机已有的绑定，在当前标签页打开工作区。其他浏览器不会获得授权。")
                AccessButton("登录当前页", !busy) { enter(current.origin, sameTab = true) }
                TextButton(onClick = close, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            }
            is AccessPage.Review -> ReviewView(current, current.code.origin in origins, !busy,
                retry = { runTask { review(current.code, current.fromPage) } },
                rescan = { if (current.fromPage) close() else { home(); scanning = true } },
                submit = { submit(current, it) }, cancel = ::home)
            is AccessPage.Share -> {
                val seconds = secondsLeft(current.deadline)
                if (seconds > 0) ShareCode(selected, current.image, duration(seconds))
                else {
                    Text("配对码已过期")
                    AccessButton("重新生成", !busy, action = ::share)
                }
                TextButton(onClick = ::back, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("完成") }
            }
            is AccessPage.Result -> {
                AccessSummary(current.label, current.origin, current.note, success = true)
                if (current.paired) AccessButton("打开工作区", !busy) { enter(current.origin) }
                if (!current.paired) AccessButton("完成", !busy, action = close)
                TextButton(onClick = ::home, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (source == null) "返回设备列表" else "返回网页")
                }
            }
        }
    }
}

@Composable
private fun AccessScaffold(page: AccessPage, busy: Boolean, error: String, back: () -> Unit,
                           close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (page == AccessPage.Home) Image(painterResource(R.drawable.amber_gem), null,
                            Modifier.size(48.dp).padding(10.dp))
                        else IconButton(onClick = back, enabled = !busy) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                        Text(page.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = close, enabled = !busy) { Icon(Icons.Default.Close, "关闭") }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
                    key(page) {
                        val scroll = rememberScrollState()
                        LaunchedEffect(error) { if (error.isNotBlank()) scroll.scrollTo(0) }
                        Column(Modifier.fillMaxWidth().verticalScroll(scroll)
                            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (error.isNotBlank()) Surface(color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                                Text(error, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                            }
                            content()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewView(page: AccessPage.Review, known: Boolean, enabled: Boolean, retry: () -> Unit, rescan: () -> Unit,
                       submit: (Boolean) -> Unit, cancel: () -> Unit) {
    val code = page.code
    if (code.digits == null) {
        AccessSummary(if (known) "重新绑定本机？" else "绑定这台服务器？", code.origin,
            "确认后将向此服务器发送设备型号和公钥。本机可长期访问终端和文件。" + if (known) "本机将替换旧密钥，请在设备列表中移除旧记录。" else "请确认配对码来自可信的人。",
            danger = known)
        AccessButton(if (known) "替换本机绑定" else "确认绑定", enabled, known) { submit(false) }
    } else if (!known) {
        AccessSummary("本机尚未绑定", code.origin, "请先用这台服务器的配对码绑定手机，再扫描网页登录码或管理请求。")
    } else if (page.preview == null) {
        ServerTitle(code.origin)
        if (enabled) AccessButton("重新验证", true, action = retry) else AccessNote("正在核实请求…")
    } else {
        val seconds = page.preview.deadline?.let { secondsLeft(it) }
        if (seconds != null && seconds <= 0) {
            AccessSummary("请求已过期", code.origin, "请在网页刷新二维码后重新扫描。")
        } else {
            val preview = page.preview
            val (title, note, button) = when (code.action) {
                "" -> Triple("允许网页登录？", "登录后可操作终端和文件。" +
                    (if (preview.hours != null) "有效期 ${preview.hours} 小时。" else "") +
                    "仅确认自己发起的登录。", "确认登录")
                "invite" -> Triple("允许添加手机？", "网页将显示一次性配对码。新手机绑定后可长期访问终端和文件。", "允许生成配对码")
                "reset" -> Triple("重置所有绑定？", "所有手机将解绑，全部浏览器会退出。请立即在网页上重新扫码绑定。", "确认重置")
                else -> Triple("移除这台手机？", preview.name + " · " + code.action.removePrefix("remove.").take(6) +
                    " 授权的浏览器将全部退出。", "确认移除")
            }
            val danger = code.action.isNotEmpty() && code.action != "invite"
            val detail = if (seconds == null) "旧版服务器 · 无法预览浏览器信息" else
                preview.client + " · 剩余 " + duration(seconds)
            AccessSummary(title, code.origin, note, code.digits, detail, danger)
            AccessButton(button, enabled, danger) { submit(false) }
            OutlinedButton(onClick = { if (seconds == null) cancel() else submit(true) }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(if (seconds == null) "取消" else "拒绝请求")
            }
            return
        }
    }
    if (code.digits != null && enabled) {
        AccessButton(if (page.fromPage) "返回网页" else "重新扫码", true, action = rescan)
        if (page.fromPage) return
    }
    TextButton(onClick = cancel, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(if (code.digits == null) "取消绑定" else "返回设备列表")
    }
}
