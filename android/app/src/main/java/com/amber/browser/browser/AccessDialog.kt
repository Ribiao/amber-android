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
import com.amber.browser.appString
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import kotlinx.coroutines.*

// Never persist scanned tokens, screenshots or pending confirmations in a
// saved-state bundle. Returning from the album only starts a review.
private sealed class AccessPage(val title: Int) {
    data object Reading : AccessPage(R.string.scan_page)
    data object Home : AccessPage(R.string.scan_devices)
    data object Test : AccessPage(R.string.test_connection)
    data object Devices : AccessPage(R.string.manage_share)
    class LocalLogin(val origin: String) : AccessPage(R.string.local_login)
    class Review(val code: AccessCode, val fromPage: Boolean, val preview: RequestPreview? = null) : AccessPage(R.string.review_request)
    class Result(val origin: String, val label: String, val note: String, val paired: Boolean = false) : AccessPage(R.string.review_result)
    class Share(val image: ImageBitmap, val deadline: Long) : AccessPage(R.string.share_server)
    class Confirm(val label: String, val note: String, val button: String,
                  val danger: Boolean = true, val accept: () -> Unit) : AccessPage(R.string.confirm_action)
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
        error = appString(R.string.page_changed)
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
                error = appString(R.string.wrong_server)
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
            if (code == null) error = appString(R.string.missing_qr)
            else review(code, fromPage = true)
        }
    }
    if (page == AccessPage.Reading) {
        if (error.isNotEmpty()) {
            AlertDialog(onDismissRequest = close,
                title = { Text(appString(R.string.scan_page)) }, text = { Text(error) },
                confirmButton = { TextButton(onClick = close) { Text(appString(R.string.back_page)) } })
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
            pair -> AccessPage.Result(code.origin, appString(R.string.paired), appString(R.string.paired_hint), true)
            decline -> AccessPage.Result(code.origin, appString(R.string.declined), appString(R.string.declined_hint))
            code.action.isEmpty() -> AccessPage.Result(code.origin, appString(R.string.approved), appString(R.string.approved_hint))
            else -> AccessPage.Result(code.origin, appString(R.string.action_approved), appString(R.string.action_hint))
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
            if (code == null) error = appString(R.string.missing_image_qr) else review(code)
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
                    label = { Text(appString(R.string.server_domain)) }, placeholder = { Text("server.example.com") })
                AccessNote(appString(R.string.test_hint))
                AccessButton(if (busy) appString(R.string.connecting_progress) else appString(R.string.test_connection), !busy && server.isNotBlank()) {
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
                        go(AccessPage.Confirm(appString(R.string.share_server), appString(R.string.share_warning),
                            appString(R.string.create_code), false, ::share))
                    }, enabled = !busy && data != null, modifier = Modifier.weight(1f)) { Text(appString(R.string.share_server)) }
                    TextButton(onClick = { manage() }, enabled = !busy) { Text(appString(R.string.refresh)) }
                }
                data?.let {
                    DeviceList(it, !busy, remove = { id, name, self, last ->
                        val warning = if (last) appString(R.string.last_phone) else ""
                        go(AccessPage.Confirm(if (self) appString(R.string.unpair_title) else appString(R.string.remove_title),
                            appString(R.string.unpair_warning, name, warning), if (self) appString(R.string.unpair) else appString(R.string.remove_phone)) {
                            if (!self) manage("remove", id) else runTask {
                                withContext(Dispatchers.IO) {
                                    access.action(selected, "remove", id)
                                    access.forget(selected)
                                }
                                home()
                            }
                        })
                    }, kick = { id, client ->
                        go(AccessPage.Confirm(appString(R.string.signout_title), appString(R.string.signout_warning, client),
                            appString(R.string.signout_browser)) { manage("kick", id) })
                    }, all = {
                        go(AccessPage.Confirm(appString(R.string.signout_all_title), appString(R.string.signout_all_hint),
                            appString(R.string.signout_all)) { manage("all") })
                    })
                }
                if (!busy && data == null) TextButton(onClick = {
                    go(AccessPage.Confirm(appString(R.string.forget_title), appString(R.string.forget_hint), appString(R.string.forget)) {
                        runTask { withContext(Dispatchers.IO) { access.forget(selected) }; home() }
                    })
                }) { Text(appString(R.string.forget_server)) }
            }
            is AccessPage.Confirm -> {
                AccessSummary(current.label, selected, current.note, danger = current.danger)
                AccessButton(current.button, !busy, current.danger, current.accept)
                TextButton(onClick = ::back, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(appString(R.string.cancel)) }
            }
            is AccessPage.LocalLogin -> {
                AccessSummary(appString(R.string.login_here_title), current.origin, appString(R.string.login_here_hint))
                AccessButton(appString(R.string.login_here), !busy) { enter(current.origin, sameTab = true) }
                TextButton(onClick = close, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(appString(R.string.cancel)) }
            }
            is AccessPage.Review -> ReviewView(current, current.code.origin in origins, !busy,
                retry = { runTask { review(current.code, current.fromPage) } },
                rescan = { if (current.fromPage) close() else { home(); scanning = true } },
                submit = { submit(current, it) }, cancel = ::home)
            is AccessPage.Share -> {
                val seconds = secondsLeft(current.deadline)
                if (seconds > 0) ShareCode(selected, current.image, duration(seconds))
                else {
                    Text(appString(R.string.code_expired))
                    AccessButton(appString(R.string.regenerate), !busy, action = ::share)
                }
                TextButton(onClick = ::back, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(appString(R.string.done)) }
            }
            is AccessPage.Result -> {
                AccessSummary(current.label, current.origin, current.note, success = true)
                if (current.paired) AccessButton(appString(R.string.open_workspace), !busy) { enter(current.origin) }
                if (!current.paired) AccessButton(appString(R.string.done), !busy, action = close)
                TextButton(onClick = ::home, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (source == null) appString(R.string.back_devices) else appString(R.string.back_page))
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
                        else IconButton(onClick = back, enabled = !busy) { Icon(Icons.AutoMirrored.Filled.ArrowBack, appString(R.string.back)) }
                        Text(appString(page.title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = close, enabled = !busy) { Icon(Icons.Default.Close, appString(R.string.close)) }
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
        AccessSummary(if (known) appString(R.string.repair_title) else appString(R.string.pair_title), code.origin,
            appString(R.string.pair_warning) + if (known) appString(R.string.replace_hint) else appString(R.string.trusted_code),
            danger = known)
        AccessButton(if (known) appString(R.string.replace_key) else appString(R.string.confirm_pair), enabled, known) { submit(false) }
    } else if (!known) {
        AccessSummary(appString(R.string.unpaired), code.origin, appString(R.string.pair_first))
    } else if (page.preview == null) {
        ServerTitle(code.origin)
        if (enabled) AccessButton(appString(R.string.verify_again), true, action = retry) else AccessNote(appString(R.string.verifying))
    } else {
        val seconds = page.preview.deadline?.let { secondsLeft(it) }
        if (seconds != null && seconds <= 0) {
            AccessSummary(appString(R.string.request_expired), code.origin, appString(R.string.refresh_qr))
        } else {
            val preview = page.preview
            val (title, note, button) = when (code.action) {
                "" -> Triple(appString(R.string.login_title), appString(R.string.login_warning) +
                    (if (preview.hours != null) appString(R.string.login_hours, preview.hours) else "") +
                    appString(R.string.login_trust), appString(R.string.confirm_login))
                "invite" -> Triple(appString(R.string.invite_title), appString(R.string.invite_hint), appString(R.string.allow_code))
                "reset" -> Triple(appString(R.string.reset_title), appString(R.string.reset_hint), appString(R.string.reset_confirm))
                else -> Triple(appString(R.string.remove_title), appString(R.string.remove_warning,
                    preview.name + " · " + code.action.removePrefix("remove.").take(6)), appString(R.string.confirm_remove))
            }
            val danger = code.action.isNotEmpty() && code.action != "invite"
            val detail = if (seconds == null) appString(R.string.legacy_server) else
                appString(R.string.time_left, preview.client, duration(seconds))
            AccessSummary(title, code.origin, note, code.digits, detail, danger)
            AccessButton(button, enabled, danger) { submit(false) }
            OutlinedButton(onClick = { if (seconds == null) cancel() else submit(true) }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(if (seconds == null) appString(R.string.cancel) else appString(R.string.decline))
            }
            return
        }
    }
    if (code.digits != null && enabled) {
        AccessButton(if (page.fromPage) appString(R.string.back_page) else appString(R.string.rescan), true, action = rescan)
        if (page.fromPage) return
    }
    TextButton(onClick = cancel, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(if (code.digits == null) appString(R.string.cancel_pair) else appString(R.string.back_devices))
    }
}
