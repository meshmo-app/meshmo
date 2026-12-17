package com.bitchat.android.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchat.android.R

internal enum class InfoDrawing { Bluetooth, Relays, Sealed, Antenna, Zones, Favorites, Wipe }


/** The small drawings of the info page, drawn in a 250 × 120 space and scaled to fit. */
@Composable
internal fun BrandInfoDrawing(kind: InfoDrawing) {
    if (kind == InfoDrawing.Wipe) {
        WipeScene()
        return
    }
    val measurer = rememberTextMeasurer()
    val labels = mapOf(
        "you" to stringResource(R.string.brand_info_draw_you),
        "range" to stringResource(R.string.brand_info_draw_range),
        "relay" to stringResource(R.string.brand_info_draw_relay),
        "region" to stringResource(R.string.brand_info_draw_region),
        "city" to stringResource(R.string.brand_info_draw_city),
        "neighborhood" to stringResource(R.string.brand_info_draw_neighborhood),
        "far" to stringResource(R.string.brand_info_draw_far),
    )
    Canvas(Modifier.fillMaxWidth().aspectRatio(250f / 120f)) {
        val unit = size.width / 250f
        val painter = InfoPainter(this, unit, measurer)
        painter.box(0f, 0f, 250f, 120f, 12f, BrandPalette.Pale)
        when (kind) {
            InfoDrawing.Bluetooth -> painter.bluetooth()
            InfoDrawing.Relays -> painter.relays(labels)
            InfoDrawing.Sealed -> painter.sealed()
            InfoDrawing.Antenna -> painter.antenna(labels)
            InfoDrawing.Zones -> painter.zones(labels)
            InfoDrawing.Favorites -> painter.favorites()
            InfoDrawing.Wipe -> Unit
        }
    }
}

/** Draws in drawing units, so the shapes read like the mockup's coordinates. */
private class InfoPainter(val scope: DrawScope, val u: Float, val measurer: TextMeasurer) {
    fun p(x: Float, y: Float) = Offset(x * u, y * u)

    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color) =
        scope.drawRoundRect(color, p(x, y), Size(w * u, h * u), CornerRadius(r * u))

    fun phone(x: Float, y: Float, w: Float = 26f, h: Float = 44f) = box(x, y, w, h, w * 0.23f, BrandPalette.Forest)

    fun stroke(path: Path, color: Color, width: Float, dash: FloatArray? = null) = scope.drawPath(
        path,
        color,
        style = Stroke(width * u, cap = StrokeCap.Round, pathEffect = dash?.let { PathEffect.dashPathEffect(FloatArray(it.size) { i -> it[i] * u }) }),
    )

    fun path(build: Path.() -> Unit) = Path().apply(build)
    fun Path.m(x: Float, y: Float) = moveTo(x * u, y * u)
    fun Path.l(x: Float, y: Float) = lineTo(x * u, y * u)
    fun Path.q(cx: Float, cy: Float, x: Float, y: Float) = quadraticTo(cx * u, cy * u, x * u, y * u)
    fun Path.c(c1x: Float, c1y: Float, c2x: Float, c2y: Float, x: Float, y: Float) = cubicTo(c1x * u, c1y * u, c2x * u, c2y * u, x * u, y * u)

    fun label(text: String, x: Float, y: Float, color: Color, size: Float = 10f, bold: Boolean = false, centered: Boolean = true) {
        val layout = measurer.measure(text, TextStyle(color = color, fontSize = (size * u / scope.density / scope.fontScale).sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
        val left = if (centered) x * u - layout.size.width / 2f else x * u
        scope.drawText(layout, topLeft = Offset(left, y * u - layout.size.height / 2f))
    }

    fun bluetooth() {
        phone(50f, 36f)
        phone(174f, 36f)
        stroke(path {
            m(84f, 52f); q(92f, 58f, 84f, 64f)
            m(92f, 46f); q(106f, 58f, 92f, 70f)
            m(166f, 52f); q(158f, 58f, 166f, 64f)
            m(158f, 46f); q(144f, 58f, 158f, 70f)
        }, BrandPalette.Apricot, 3f)
        scope.rotate(-6f, pivot = p(125f, 55f)) { box(108f, 44f, 34f, 22f, 3f, BrandPalette.Apricot) }
    }

    fun relays(labels: Map<String, String>) {
        scope.drawCircle(BrandPalette.Stone, 50f * u, p(110f, 64f), style = Stroke(1.2f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * u, 6f * u))))
        scope.drawCircle(BrandPalette.Ivory, 28f * u, p(110f, 64f))
        scope.drawCircle(BrandPalette.Forest, 28f * u, p(110f, 64f), style = Stroke(1.2f * u))
        scope.drawCircle(BrandPalette.Forest, 13f * u, p(110f, 64f))
        label(labels.getValue("you"), 110f, 64f, BrandPalette.Ivory, bold = true)
        phone(140f, 44f, 10f, 16f)
        phone(204f, 82f, 10f, 16f)
        phone(46f, 20f, 10f, 16f)
        stroke(path {
            m(150f, 54f); q(194f, 58f, 206f, 80f)
            m(98f, 52f); q(72f, 32f, 58f, 30f)
        }, BrandPalette.Apricot, 2f, floatArrayOf(4f, 4f))
        label(labels.getValue("range"), 110f, 103f, BrandPalette.Forest)
        label(labels.getValue("relay"), 209f, 108f, BrandPalette.Rust, bold = true)
    }

    fun sealed() {
        phone(30f, 36f)
        phone(194f, 36f)
        stroke(path { m(62f, 58f); l(188f, 58f) }, BrandPalette.Apricot, 3f, floatArrayOf(6f, 6f))
        stroke(path { m(115f, 46f); l(115f, 38f); c(115f, 25f, 135f, 25f, 135f, 38f); l(135f, 46f) }, BrandPalette.Rust, 4f)
        box(105f, 44f, 40f, 30f, 6f, BrandPalette.Rust)
    }

    /** A phone linked to its radio box, whose waves go far (iOS: BrandInfoDrawing.antenna). */
    fun antenna(labels: Map<String, String>) {
        phone(18f, 38f)
        stroke(path { m(51f, 60f); l(79f, 60f) }, BrandPalette.Forest, 2.5f, floatArrayOf(1f, 6f))
        box(86f, 44f, 34f, 36f, 5f, BrandPalette.Apricot)
        box(92f, 51f, 22f, 12f, 2f, BrandPalette.Ink)
        stroke(path { m(112f, 44f); l(112f, 20f) }, BrandPalette.Ink, 3f)
        scope.drawCircle(BrandPalette.Ink, 4f * u, p(112f, 18f))
        stroke(path {
            m(132f, 48f); q(144f, 60f, 132f, 72f)
            m(144f, 39f); q(162f, 60f, 144f, 81f)
            m(156f, 30f); q(178f, 60f, 156f, 90f)
        }, BrandPalette.Forest, 3f)
        label(labels.getValue("far"), 213f, 60f, BrandPalette.Rust, bold = true)
    }

    fun zones(labels: Map<String, String>) {
        scope.drawRoundRect(BrandPalette.Stone, p(20f, 14f), Size(210f * u, 92f * u), CornerRadius(10f * u), style = Stroke(1.2f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * u, 5f * u))))
        scope.drawRoundRect(BrandPalette.Rust, p(60f, 30f), Size(130f * u, 60f * u), CornerRadius(8f * u), style = Stroke(1.2f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * u, 5f * u))))
        box(98f, 46f, 54f, 28f, 6f, BrandPalette.Apricot)
        scope.drawCircle(BrandPalette.Forest, 6f * u, p(125f, 60f))
        label(labels.getValue("region"), 28f, 22f, BrandPalette.Stone, centered = false)
        label(labels.getValue("city"), 67f, 38f, BrandPalette.Rust, centered = false)
        label(labels.getValue("neighborhood"), 125f, 82f, BrandPalette.Ink)
    }

    fun favorites() {
        phone(40f, 44f)
        phone(184f, 44f)
        label("★", 53f, 32f, BrandPalette.Rust, size = 14f)
        label("★", 197f, 32f, BrandPalette.Rust, size = 14f)
        scope.drawOval(BrandPalette.Apricot, p(91f, 27f), Size(68f * u, 34f * u))
        stroke(path {
            m(70f, 66f); q(96f, 72f, 108f, 56f)
            m(180f, 66f); q(154f, 72f, 142f, 56f)
        }, BrandPalette.Apricot, 2.5f, floatArrayOf(4f, 4f))
    }
}

/** The home band in miniature, with rings around the logo: three quick taps there erase everything. */
@Composable
private fun WipeScene() {
    Column(
        Modifier
            .fillMaxWidth()
            .height(156.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(BrandPalette.Pale)
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(BrandPalette.Forest, RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = passmotLogo(onForest = true),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier
                    .size(width = 34.dp, height = 27.dp)
                    .drawBehind {
                        // Three fading rings centered on the logo: that is where to tap.
                        listOf(20.dp to 1f, 27.dp to 0.6f, 34.dp to 0.3f).forEach { (radius, alpha) ->
                            drawCircle(BrandPalette.Apricot.copy(alpha = alpha), radius.toPx(), style = Stroke(2.dp.toPx()))
                        }
                    },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.brand_home_title),
                color = BrandPalette.Ivory,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Outlined.Info, contentDescription = null, tint = BrandPalette.Ivory, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Filled.Settings, contentDescription = null, tint = BrandPalette.Ivory, modifier = Modifier.size(15.dp))
        }
        PaperEdge(dark = false)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, top = 6.dp)) {
            Icon(Icons.Filled.NorthWest, contentDescription = null, tint = BrandPalette.Brick, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.brand_info_draw_wipe), color = BrandPalette.Brick, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}
