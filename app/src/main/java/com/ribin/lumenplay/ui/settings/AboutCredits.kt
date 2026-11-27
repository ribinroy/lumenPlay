package com.ribin.lumenplay.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.prefs.SettingsSection

/** Who built LumenPlay: shown in About with a QR code per link (TVs rarely have a browser). */
internal val CREDIT_LINKS = listOf(
    Triple("site", "ribinroy.com", "https://ribinroy.com"),
    Triple("github", "github.com/ribinroy", "https://github.com/ribinroy"),
)

/** "Built by Ribin Roy" with the logo mark. */
@Composable
fun CreditRow(vm: SettingsViewModel) {
    GlassRow(
        Modifier.focusKey(vm, SettingsSection.ABOUT, "credit"),
        minHeight = 48.dp,
        onFocus = { if (it) vm.lastFocusedKey[SettingsSection.ABOUT] = "credit" },
        onClick = {},
    ) {
        Image(painterResource(R.drawable.lumen_logo), contentDescription = null, modifier = Modifier.size(22.dp))
        HSpace(12.dp)
        RowText("Built by Ribin Roy", "Design and code. Scan a code below with your phone.")
    }
}

/** One link: clean text + a small QR code. OK opens a browser only if one is installed. */
@Composable
fun CreditLinkRow(vm: SettingsViewModel, id: String, label: String, url: String) {
    val context = LocalContext.current
    val canOpen = remember(url) { browserIntent(context, url) != null }
    GlassRow(
        Modifier.focusKey(vm, SettingsSection.ABOUT, id),
        minHeight = 72.dp,
        onFocus = { if (it) vm.lastFocusedKey[SettingsSection.ABOUT] = id },
        onClick = { browserIntent(context, url)?.let { runCatching { context.startActivity(it) } } },
    ) {
        RowText(label, if (canOpen) "Scan the code, or press OK to open" else "Scan the code with your phone")
        HSpace(14.dp)
        QrCode(url, size = 60.dp)
    }
}

/** ACTION_VIEW for [url] if something can open it (resolved first), else null. */
private fun browserIntent(context: Context, url: String): Intent? {
    val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return i.takeIf { runCatching { it.resolveActivity(context.packageManager) }.getOrNull() != null }
}

/** QR code drawn locally (zxing encoder, no network): dark modules on a white tile. */
@Composable
fun QrCode(text: String, size: Dp, modifier: Modifier = Modifier) {
    val matrix = remember(text) { encodeQr(text) }
    Box(
        modifier
            .size(size)
            .background(Color.White, RoundedCornerShape(6.dp))
            .padding(4.dp) // quiet zone
            .drawWithCache {
                val path = Path()
                if (matrix != null) {
                    val cell = this.size.minDimension / matrix.width
                    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                        if (matrix[x, y]) path.addRect(Rect(Offset(x * cell, y * cell), Size(cell + 0.35f, cell + 0.35f)))
                    }
                }
                onDrawBehind { drawPath(path, Color(0xFF0B0F18)) }
            },
    )
}

private fun encodeQr(text: String): BitMatrix? = runCatching {
    QRCodeWriter().encode(
        text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )
}.getOrNull()
