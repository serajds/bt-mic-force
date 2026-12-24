package com.btmicforce

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val Fold = 26.dp
private val SheetShape = CutCornerShape(topEnd = Fold)

/** شكل الأزرار: زاويتان مقصوصتان كشريط ورق. */
val PaperButtonShape = CutCornerShape(topEnd = 12.dp, bottomStart = 12.dp)

private fun DrawScope.facet(color: Color, a: Offset, b: Offset, c: Offset, d: Offset = c) =
    polygon(color, listOf(a, b, c, d))

private fun DrawScope.polygon(color: Color, points: List<Offset>) {
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(path, color)
}

/** يحوّل الموضع من جهة بداية السطر إلى إحداثي فعلي، فتنعكس الطيات مع العربية. */
private fun DrawScope.at(x: Float, y: Float) =
    Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - x else x, y)

/** خلفية الشاشة: ورقة كبيرة عليها آثار طي خفيفة. */
fun Modifier.creasedPaper(base: Color) = drawBehind {
    val w = size.width
    val h = size.height
    drawRect(base)
    facet(Color.White.copy(alpha = 0.45f), at(0f, 0f), at(w * 0.72f, 0f), at(0f, h * 0.38f))
    facet(Color.White.copy(alpha = 0.25f), at(w, h * 0.22f), at(w, h * 0.7f), at(w * 0.3f, h * 0.5f))
    facet(Color.Black.copy(alpha = 0.025f), at(0f, h * 0.38f), at(w * 0.3f, h * 0.5f), at(0f, h))
    facet(Color.Black.copy(alpha = 0.04f), at(w, h * 0.7f), at(w, h), at(w * 0.15f, h))
}

/** ورقة زاويتها العليا مثنية؛ والورقة الملوّنة تظهر عليها أوجه الطي أيضاً. */
@Composable
fun PaperSheet(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = contentColorFor(color),
    flap: Color = MaterialTheme.colorScheme.primaryContainer,
    faceted: Float = 0f,
    content: @Composable () -> Unit,
) = Surface(
    color = color,
    contentColor = contentColor,
    shape = SheetShape,
    modifier = modifier
        .fillMaxWidth()
        .shadow(5.dp, SheetShape, ambientColor = Color(0xFF29504A), spotColor = Color(0xFF29504A)),
) {
    Box(
        Modifier.drawWithContent {
            val w = size.width
            val h = size.height
            val f = Fold.toPx()
            if (faceted > 0f) {
                facet(Color.White.copy(alpha = 0.05f * faceted), at(0f, 0f), at(w * 0.55f, 0f), at(w * 0.2f, h))
                facet(Color.Black.copy(alpha = 0.10f * faceted), at(w * 0.55f, 0f), at(w, h * 0.55f), at(w * 0.2f, h))
                facet(Color.Black.copy(alpha = 0.20f * faceted), at(w, h * 0.55f), at(w, h), at(w * 0.2f, h))
            }
            // ظل الثنية على الورقة ثم الثنية نفسها بوجهين
            facet(Color.Black.copy(alpha = 0.07f), at(w - f, 0f), at(w, f), at(w - f * 1.2f, f * 1.2f))
            facet(flap, at(w - f, 0f), at(w, f), at(w - f, f))
            facet(Color.Black.copy(alpha = 0.10f), at(w - f / 2, f / 2), at(w, f), at(w - f, f))
            drawContent()
        }
    ) { content() }
}

/** شارة الأيقونة: معيّن سداسي مطوي من ستة أوجه. */
@Composable
fun PaperBadge(@DrawableRes icon: Int, active: Boolean, onColor: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val base = when {
        onColor -> Color.White
        active -> scheme.primary
        else -> scheme.surfaceContainerHighest
    }
    val tint = when {
        onColor -> scheme.primary
        active -> scheme.onPrimary
        else -> scheme.onSurfaceVariant
    }
    Box(
        Modifier.size(50.dp).drawBehind {
            val w = size.width
            val h = size.height
            val points = listOf(
                Offset(w * 0.5f, 0f), Offset(w * 0.95f, h * 0.25f), Offset(w * 0.95f, h * 0.75f),
                Offset(w * 0.5f, h), Offset(w * 0.05f, h * 0.75f), Offset(w * 0.05f, h * 0.25f),
            )
            polygon(base, points)
            val shades = listOf(0f, 0.06f, 0.14f, 0.18f, 0.10f, 0.03f)
            points.forEachIndexed { i, point ->
                facet(Color.Black.copy(alpha = shades[i]), point, points[(i + 1) % 6], center)
            }
        },
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icon), contentDescription = null, tint = tint) }
}

/** مفتاح ورقي للعرض فقط؛ النقر والوصف لقارئ الشاشة على الصف الذي يحويه. */
@Composable
fun PaperSwitch(checked: Boolean, onColor: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val progress by animateFloatAsState(if (checked) 1f else 0f, label = "switch")
    val trackOn = if (onColor) Color(0xFF063F39) else scheme.primary
    Canvas(Modifier.size(width = 54.dp, height = 30.dp)) {
        val w = size.width
        val h = size.height
        val cut = h * 0.3f
        val track = Path().apply {
            moveTo(cut, 0f); lineTo(w - cut, 0f); lineTo(w, cut); lineTo(w, h - cut)
            lineTo(w - cut, h); lineTo(cut, h); lineTo(0f, h - cut); lineTo(0f, cut); close()
        }
        drawPath(track, lerp(scheme.surfaceContainerHighest, trackOn, progress))
        drawPath(track, lerp(scheme.outline, trackOn, progress), style = Stroke(1.5.dp.toPx()))
        val c = at(h / 2 + (w - h) * progress, h / 2)
        val r = h * 0.38f
        val thumb = lerp(scheme.outline, Color.White, progress)
        facet(thumb, Offset(c.x, c.y - r), Offset(c.x + r, c.y), Offset(c.x, c.y + r), Offset(c.x - r, c.y))
        facet(Color.Black.copy(alpha = 0.16f), Offset(c.x, c.y - r), Offset(c.x + r, c.y), Offset(c.x, c.y + r))
    }
}
