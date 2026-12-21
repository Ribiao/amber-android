package com.amber.browser.browser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.amber.browser.R
import com.amber.browser.appString
import com.google.zxing.LuminanceSource
import com.google.zxing.Result
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.Decoder
import com.journeyapps.barcodescanner.DecoderFactory
import kotlinx.coroutines.delay

private val gold = accessGold
private val ink = Color(0xFF12151B)

@Composable
internal fun AccessScanner(onClose: () -> Unit, album: () -> Unit, scanned: (AccessCode) -> Unit) {
    val context = LocalContext.current
    fun hasCamera() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasCamera()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) {
        granted = hasCamera()
        onPauseOrDispose { }
    }
    var failed by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    val flash = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH) }
    val live = granted && !failed
    LaunchedEffect(invalid) {
        if (invalid) { delay(1800); invalid = false }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        securePolicy = SecureFlagPolicy.SecureOn,
    )) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            if (window != null) WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().background(ink)) {
            val compact = maxHeight < 540.dp || maxWidth > maxHeight
            val side = minOf(maxWidth * .72f, maxHeight * (if (compact) .56f else .46f), 338.dp)
            val size = with(LocalDensity.current) { side.roundToPx() }
            if (live) {
                CameraFeed(size, torch, { failed = true }) { raw ->
                    val code = AccessCode.parse(raw)
                    if (code == null) invalid = true else scanned(code)
                }
            }
            Finder(side, live)
            val topSpace = (maxHeight - side) / 2
            Box(Modifier.fillMaxWidth().height(topSpace).statusBarsPadding()) {
                IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 8.dp).background(Color.White.copy(.12f), CircleShape)) {
                    Icon(Icons.Default.Close, appString(R.string.close_scanner), tint = Color.White)
                }
                Row(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).height(48.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Image(painterResource(R.drawable.amber_gem), null, Modifier.size(22.dp))
                    Text("Amber", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                }
                if (!compact) Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(appString(R.string.scan_qr), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(if (live) appString(R.string.scan_target) else appString(R.string.scan_screenshot), color = Color.White.copy(.82f), fontSize = 14.sp)
                }
            }
            if (!live) Column(Modifier.align(Alignment.Center).width(side).padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(36.dp), tint = gold)
                Text(if (failed) appString(R.string.camera_error) else appString(R.string.camera_required), color = Color.White, fontSize = 14.sp)
                TextButton(onClick = {
                    if (failed) failed = false else context.startActivity(Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
                }) { Text(if (failed) appString(R.string.retry) else appString(R.string.open_settings), color = gold) }
            }
            if (invalid) Text(appString(R.string.invalid_code), color = Color.White,
                modifier = Modifier.align(Alignment.Center).background(ink.copy(.85f), CircleShape).padding(12.dp))
            Row(modifier = if (compact) Modifier.align(Alignment.CenterEnd).navigationBarsPadding().padding(end = 10.dp)
                else Modifier.align(Alignment.BottomCenter).height(topSpace).navigationBarsPadding(),
                verticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                        ScanAction(R.drawable.ic_album, appString(R.string.gallery), false, album)
                        if (!compact && live && flash) ScanAction(R.drawable.ic_torch,
                            if (torch) appString(R.string.flash_off) else appString(R.string.flashlight), torch) { torch = !torch }
                    }
                    if (compact && live && flash) ScanAction(R.drawable.ic_torch,
                        if (torch) appString(R.string.flash_off) else appString(R.string.flashlight), torch) { torch = !torch }
                }
            }
        }
    }
}

@Composable
private fun ScanAction(icon: Int, label: String, selected: Boolean, click: () -> Unit) {
    Column(Modifier.clip(MaterialTheme.shapes.large).clickable(onClick = click).width(76.dp).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(58.dp).background(if (selected) gold else Color.White.copy(.14f), CircleShape)
            .border(1.dp, Color.White.copy(.18f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(26.dp), tint = if (selected) ink else Color.White)
        }
        Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CameraFeed(size: Int, torch: Boolean, error: () -> Unit, scan: (String) -> Unit) {
    val context = LocalContext.current
    val onScan by rememberUpdatedState(scan)
    val camera = remember(size) {
        BarcodeView(context).apply {
            isUseTextureView = true
            framingRectSize = com.journeyapps.barcodescanner.Size(size, size)
            decoderFactory = DecoderFactory {
                object : Decoder(QRCodeReader()) {
                    private var frame = 0
                    override fun decode(source: LuminanceSource): Result? {
                        // Alternate occasionally instead of decoding every frame twice.
                        return super.decode(if (++frame % 5 == 0) source.quarterTurn() else source)
                    }
                }
            }
            addStateListener(object : CameraPreview.StateListener {
                override fun previewSized() {}
                override fun previewStarted() {}
                override fun previewStopped() {}
                override fun cameraClosed() {}
                override fun cameraError(exception: Exception) { error() }
            })
        }
    }
    key(camera) {
        AndroidView(factory = { camera }, modifier = Modifier.fillMaxSize(),
            update = { it.setTorch(torch) })
        LifecycleResumeEffect(camera) {
            camera.resume()
            camera.decodeContinuous { onScan(it.text) }
            onPauseOrDispose {
                camera.stopDecoding()
                camera.pause()
            }
        }
    }
}

@Composable
private fun Finder(side: Dp, live: Boolean) {
    val sweep = if (live) rememberInfiniteTransition(label = "Scan").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "Scanner sweep") else null
    Canvas(Modifier.fillMaxSize()) {
        val width = side.toPx()
        val bounds = Rect(center, width / 2)
        val radius = 24.dp.toPx()
        val frame = Path().apply { addRoundRect(RoundRect(bounds, CornerRadius(radius))) }
        clipPath(frame, ClipOp.Difference) {
            drawRect(Brush.verticalGradient(listOf(ink.copy(.92f), ink.copy(.56f), ink.copy(.52f), ink.copy(.95f))))
        }
        drawPath(frame, Color.White.copy(.32f), style = Stroke(1.dp.toPx()))
        val corner = Path().apply {
            moveTo(bounds.left, bounds.top + radius * 1.85f)
            lineTo(bounds.left, bounds.top + radius)
            arcTo(Rect(bounds.topLeft, Size(radius * 2, radius * 2)), 180f, 90f, false)
            lineTo(bounds.left + radius * 1.85f, bounds.top)
        }
        repeat(4) { i ->
            rotate(i * 90f) { drawPath(corner, gold, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round)) }
        }
        if (sweep != null) {
            val y = bounds.top + radius + (width - radius * 2) * sweep.value
            val start = Offset(bounds.left + 12.dp.toPx(), y)
            val end = Offset(bounds.right - 12.dp.toPx(), y)
            drawLine(Brush.horizontalGradient(listOf(Color.Transparent, gold.copy(.8f), Color.Transparent),
                start.x, end.x), start, end, strokeWidth = 1.6.dp.toPx())
        }
    }
}
