package com.bitchat.android.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.services.VerificationService
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.ScannerView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The code's side; the card around it, the button and the text below share its width. */
private val CODE_SIDE = 290.dp
/** How often my code is made again, well within the 5 minutes it is accepted for. */
private const val CODE_REFRESH_MS = 120_000L
private const val OUT_OF_RANGE_RETRY_MS = 1_500L

/**
 * "Se scanner", from the round button beside "Write" (iOS BrandScan.swift): my bitchat
 * verification code, which the camera replaces in the same card when the button below is
 * tapped. Scanning someone's code runs bitchat's own QR verification (they must be in
 * Bluetooth range); a Meshmo antenna code opens its antenna conversation, as in the antenna
 * screens. [onOpen] gets the conversation once the sheet closes.
 *
 * Both ways: after scanning someone, my code comes back for them to scan, and their phone,
 * told by [BrandScanSignal], turns to its camera. Once they have scanned mine, the
 * conversation opens on both phones.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandScanSheet(viewModel: ChatViewModel, onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = brandIsDark()
    val density = LocalDensity.current
    var bandHeight by remember { mutableStateOf(0.dp) }
    val nickname by viewModel.nickname.collectAsStateWithLifecycle()
    // A code is refused 5 minutes after it was made: it is made again while the screen stays open.
    val myCode by produceState(remember(nickname) { viewModel.buildMyQRString(nickname, viewModel.getCurrentNpub()) }, nickname) {
        while (true) {
            value = viewModel.buildMyQRString(nickname, viewModel.getCurrentNpub())
            delay(CODE_REFRESH_MS)
        }
    }
    val camera = rememberBrandCamera()
    // The camera only starts, and asks for permission, once the person taps "Scan".
    var scanning by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // One scan at a time: the camera keeps reporting the same code.
    var handled by remember { mutableStateOf(false) }
    // A code read before Bluetooth found its owner. The camera reports a code only once, so it
    // is tried again from here.
    var outOfRange by remember { mutableStateOf<String?>(null) }
    // I scanned them and show my code for their turn.
    var waitingFor by remember { mutableStateOf<String?>(null) }
    // They scanned me: my turn to scan theirs.
    var scannedBy by remember { mutableStateOf<String?>(null) }

    fun open(conversation: String) {
        handled = true
        onDismiss()
        onOpen(conversation)
    }

    fun nameOf(peerID: String): String =
        MeshServiceHolder.meshService?.getPeerNicknames()?.get(peerID)?.takeIf { it.isNotBlank() } ?: peerID.take(8)

    LaunchedEffect(Unit) {
        BrandScanSignal.scannedBy.collect { peerID ->
            if (handled && waitingFor == null) return@collect
            when (BrandScanRules.actionOnSignal(peerID, waitingFor)) {
                BrandScanRules.SignalAction.OPEN -> open(peerID)
                BrandScanRules.SignalAction.IGNORE -> return@collect
                BrandScanRules.SignalAction.SCAN -> {
                    scannedBy = peerID
                    scanning = true
                    handled = false
                    problem = null
                    outOfRange = null
                }
            }
        }
    }

    fun scanned(code: String) {
        if (handled) return
        val text = code.trim()
        val verify = VerificationService.verifyScannedQR(text)
        outOfRange = null
        if (verify != null) {
            val peerID = BrandScanRules.peerWithNoiseKey(viewModel.connectedPeers.value, verify.noiseKeyHex) { peer ->
                MeshServiceHolder.meshService?.getPeerInfo(peer)?.noisePublicKey
            }
            if (peerID == null || !viewModel.beginQRVerification(verify)) {
                problem = context.getString(R.string.brand_scan_not_in_range)
                outOfRange = text
                return
            }
            BrandScanSignal.send(peerID)
            if (BrandScanRules.opensAfterScan(peerID, scannedBy)) {
                open(peerID)
            } else {
                handled = true
                waitingFor = peerID
                scannedBy = null
                scanning = false
                problem = null
            }
            return
        }
        val address = MeshmoLxmfAddressCodec.parseQr(text)
        if (address == null) {
            problem = context.getString(R.string.brand_scan_unknown)
            return
        }
        scope.launch {
            val scan = withContext(Dispatchers.IO) {
                runCatching { MeshmoLxmf.acceptScanned(context, address) }.getOrDefault(MeshmoLxmf.Scan.Refused)
            }
            when (scan) {
                is MeshmoLxmf.Scan.Open -> open(scan.conversation)
                is MeshmoLxmf.Scan.LinkedTo ->
                    problem = context.getString(R.string.brand_lxmf_address_linked, MeshmoLxmf.conversationName(scan.contact))
                MeshmoLxmf.Scan.Refused -> problem = context.getString(R.string.brand_antenna_scan_invalid)
            }
        }
    }

    LaunchedEffect(outOfRange, scanning, handled) {
        val code = outOfRange
        while (code != null && BrandScanRules.retries(code, scanning, handled, stillValid = VerificationService.verifyScannedQR(code) != null)) {
            delay(OUT_OF_RANGE_RETRY_MS)
            scanned(code)
        }
    }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxSize().background(brandShades.page)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(remember { ScrollState(0) })
                    .padding(top = bandHeight, bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.padding(16.dp).widthIn(max = CODE_SIDE + 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val turn = waitingFor?.let { stringResource(R.string.brand_scan_their_turn, nameOf(it)) }
                        ?: scannedBy?.let { stringResource(R.string.brand_scan_my_turn, nameOf(it)) }
                    if (turn == null) {
                        SettingsNote(stringResource(R.string.brand_scan_intro))
                    } else {
                        ScanBanner(turn, if (waitingFor != null) Icons.Outlined.CheckCircle else Icons.Outlined.QrCodeScanner)
                    }
                    ScanCard(scanning) {
                        if (!scanning) {
                            BrandQRCode(myCode, CODE_SIDE, stringResource(R.string.brand_scan_my_code))
                        } else if (camera.isGranted) {
                            Box(Modifier.size(CODE_SIDE).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                                ScannerView(onScan = ::scanned)
                                Box(
                                    Modifier
                                        .padding(36.dp)
                                        .fillMaxSize()
                                        .border(3.dp, BrandPalette.Apricot, RoundedCornerShape(14.dp)),
                                )
                            }
                        } else {
                            Column(
                                Modifier.size(CODE_SIDE).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(stringResource(R.string.brand_antenna_camera), fontSize = 13.sp, color = BrandPalette.DangerOnPaper,
                                    textAlign = TextAlign.Center)
                                BrandCameraButton(camera, dark = false)
                            }
                        }
                        Text(
                            text = if (scanning) stringResource(R.string.brand_scan_aim) else nickname,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = BrandPalette.Ink,
                        )
                        Text(
                            text = stringResource(if (scanning) R.string.brand_scan_aim_hint else R.string.brand_scan_scan_me),
                            fontSize = 12.sp,
                            color = BrandPalette.MutedOnPaper,
                        )
                    }
                    // "Scan a code" turns the card into the camera; "Show my code" brings the code back.
                    // While the other person scans mine, the button opens our conversation.
                    val waiting = waitingFor
                    if (waiting != null) {
                        Button(
                            onClick = { open(waiting) },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Forest, contentColor = BrandPalette.Ivory),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) {
                            Text(stringResource(R.string.brand_scan_open), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                    } else Button(
                        onClick = {
                            scanning = !scanning
                            problem = null
                            outOfRange = null
                            handled = false
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Forest, contentColor = BrandPalette.Ivory),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(if (scanning) Icons.Outlined.QrCode else Icons.Outlined.QrCodeScanner, contentDescription = null)
                            Text(
                                stringResource(if (scanning) R.string.brand_scan_show else R.string.brand_scan_start),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    problem?.let { SettingsNote(it, color = SettingsDanger) }
                }
            }
            Box(Modifier.onSizeChanged { bandHeight = with(density) { it.height.toDp() } }) {
                SettingsBand(stringResource(R.string.brand_scan_title), dark, onClose = onDismiss)
            }
        }
    }
}

/** One white card: my code, or in its place the camera, the same size, while scanning. */
@Composable
private fun ScanCard(scanning: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(1.dp, SettingsLine, RoundedCornerShape(16.dp))
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** A note above the card when it is someone's turn to scan. */
@Composable
private fun ScanBanner(text: String, icon: ImageVector) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SettingsForest.copy(alpha = 0.1f))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = SettingsForest, modifier = Modifier.size(20.dp))
        Text(text, fontSize = 14.sp, color = SettingsForest)
    }
}

/**
 * "I just scanned your code", carried by the Meshmo channel (MeshmoRelay, kind SCANNED). It
 * only moves the other phone's scan screen along: verification stays bitchat's own.
 */
object BrandScanSignal {
    /** Right after a scan the Noise session may still be opening: try for this long. */
    private const val SEND_TRIES = 10
    private const val RETRY_MS = 1_000L

    private val _scannedBy = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** The peers that just scanned my code. */
    val scannedBy: SharedFlow<String> = _scannedBy
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    internal fun received(peerID: String) {
        _scannedBy.tryEmit(peerID)
    }

    fun send(peerID: String) {
        scope.launch {
            repeat(SEND_TRIES) {
                if (MeshmoRelay.sendScanned(peerID)) return@launch
                delay(RETRY_MS)
            }
        }
    }
}

/** What the scan screen decides, kept apart from the camera for the tests. */
object BrandScanRules {
    /** After my scan: open at once when they scanned me first, else show my code for them. */
    fun opensAfterScan(scanned: String, scannedBy: String?): Boolean = scanned == scannedBy

    enum class SignalAction { SCAN, OPEN, IGNORE }

    /** Keep waiting for the person we scanned if another notice arrives. */
    fun actionOnSignal(from: String, waitingFor: String?): SignalAction = when (waitingFor) {
        null -> SignalAction.SCAN
        from -> SignalAction.OPEN
        else -> SignalAction.IGNORE
    }

    /** A code whose owner was out of range is tried again while the camera is up and the code valid. */
    fun retries(code: String?, scanning: Boolean, handled: Boolean, stillValid: Boolean): Boolean =
        code != null && scanning && !handled && stillValid

    /** The connected peer whose Noise static key is [noiseKeyHex], if any. */
    fun peerWithNoiseKey(peers: List<String>, noiseKeyHex: String, noiseKey: (String) -> ByteArray?): String? {
        val wanted = noiseKeyHex.lowercase()
        return peers.firstOrNull { peer -> noiseKey(peer)?.let(MeshmoLxmfAddressCodec::hex) == wanted }
    }
}

/**
 * Meshmo's own QR code (iOS BrandQRCode.swift): round forest dots on white, rounded corner
 * marks and the logo in the middle. Error correction "Q" recovers a quarter of the code, far
 * more than the logo covers; dots stay dark on light, which every camera reads.
 */
@Composable
fun BrandQRCode(data: String, size: Dp, description: String) {
    val matrix = remember(data) { BrandQRMatrix.of(data) }
    if (matrix == null) {
        Box(Modifier.size(size).border(1.dp, SettingsLine, RoundedCornerShape(12.dp)))
        return
    }
    val cell = size / (matrix.count + 2 * BrandQRMatrix.QUIET_ZONE)
    val logo = matrix.logoCells
    val logoSide = cell * logo.width - cell
    Box(Modifier.size(size).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val unit = this.size.width / (matrix.count + 2 * BrandQRMatrix.QUIET_ZONE)
            val quiet = BrandQRMatrix.QUIET_ZONE
            drawRoundRect(Color.White, cornerRadius = CornerRadius(unit * 3))
            for (row in 0 until matrix.count) {
                for (column in 0 until matrix.count) {
                    if (!matrix.isDark(row, column) || matrix.isFinder(row, column) || logo.contains(row, column)) continue
                    val center = Offset((column + quiet + 0.5f) * unit, (row + quiet + 0.5f) * unit)
                    drawCircle(BrandPalette.Forest, radius = unit * 0.46f, center = center)
                }
            }
            for ((row, column) in matrix.finderOrigins) {
                val x = (column + quiet) * unit
                val y = (row + quiet) * unit
                drawRoundRect(
                    BrandPalette.Forest,
                    topLeft = Offset(x + unit / 2, y + unit / 2),
                    size = Size(unit * 6, unit * 6),
                    cornerRadius = CornerRadius(unit * 1.8f),
                    style = Stroke(width = unit),
                )
                drawRoundRect(
                    BrandPalette.Forest,
                    topLeft = Offset(x + unit * 2, y + unit * 2),
                    size = Size(unit * 3, unit * 3),
                    cornerRadius = CornerRadius(unit * 0.9f),
                )
            }
        }
        Box(
            Modifier
                .size(logoSide)
                .clip(RoundedCornerShape(logoSide * 0.26f))
                .background(BrandPalette.Forest)
                .padding(logoSide * 0.16f),
            contentAlignment = Alignment.Center,
        ) {
            Image(passmotLogo(onForest = true), contentDescription = null, modifier = Modifier.fillMaxSize())
        }
    }
}

/** The modules of a QR code with error correction "Q" (about 25 % may be covered). */
class BrandQRMatrix private constructor(val count: Int, private val dark: BooleanArray) {
    class LogoCells(val start: Int, val width: Int) {
        fun contains(row: Int, column: Int) = row in start until start + width && column in start until start + width
    }

    fun isDark(row: Int, column: Int) = dark[row * count + column]

    val finderOrigins: List<Pair<Int, Int>> get() = listOf(0 to 0, 0 to count - 7, count - 7 to 0)

    fun isFinder(row: Int, column: Int) =
        finderOrigins.any { (r, c) -> row in r until r + 7 && column in c until c + 7 }

    /**
     * The square left free for the logo: about a fifth of the side, so 4 % of the code, well
     * under what correction level "Q" recovers.
     */
    val logoCells: LogoCells
        get() {
            var width = maxOf(7, count / 5)
            if ((count - width) % 2 != 0) width += 1
            return LogoCells((count - width) / 2, width)
        }

    companion object {
        const val QUIET_ZONE = 2

        fun of(text: String): BrandQRMatrix? = runCatching {
            val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.Q, EncodeHintType.MARGIN to 0)
            val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            val count = bits.width
            BrandQRMatrix(count, BooleanArray(count * count) { bits.get(it % count, it / count) })
        }.getOrNull()
    }
}
