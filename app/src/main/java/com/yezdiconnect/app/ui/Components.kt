package com.yezdiconnect.app.ui

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.yezdiconnect.app.R

private val GlassShape = RoundedCornerShape(22.dp)
internal val GlassFill = Brush.verticalGradient(listOf(Color(0xFF171B24), Color(0xFF0D1016)))
internal val GlassBorder = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.04f)))

/** Two-tone, wide-spaced app name: "YEZDI" in text color, "CONNECT" in accent. */
@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    Text(
        buildAnnotatedString {
            append("YEZDI")
            withStyle(SpanStyle(color = YezdiColors.Accent)) { append("CONNECT") }
        },
        modifier = modifier,
        fontSize = 20.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.3.em,
        color = YezdiColors.Text,
    )
}

/** Big uppercase screen title with a muted subtitle. */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title.uppercase(), style = MaterialTheme.typography.headlineLarge, color = YezdiColors.Text)
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted)
        }
    }
}

/** Small, uppercase, wide-spaced label above a group of cards. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.labelMedium,
        color = YezdiColors.Muted,
    )
}

/** Smoked obsidian glass container with top-lit specular hairline border. */
@Composable
internal fun GlassTile(
    modifier: Modifier = Modifier,
    shape: Shape = GlassShape,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = Color.Transparent,
        contentColor = YezdiColors.Text,
        border = BorderStroke(1.dp, GlassBorder),
    ) {
        Column(Modifier.fillMaxWidth().background(GlassFill).padding(padding), content = content)
    }
}

/** Smoked-glass surface card used throughout the app. */
@Composable
fun SurfaceCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassTile(modifier = modifier.fillMaxWidth(), shape = GlassShape, padding = PaddingValues(18.dp), content = content)
}

/** A big number with a small label, used in two-column grids. */
@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color = YezdiColors.Text) {
    GlassTile(modifier = modifier, shape = GlassShape, padding = PaddingValues(18.dp)) {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = valueColor, maxLines = 1)
        Text(label, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted, maxLines = 1)
    }
}

/** Two equal tiles side by side. */
@Composable
fun TileRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** Full-width accent button. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            containerColor = YezdiColors.Accent,
            contentColor = YezdiColors.OnAccent,
            disabledContainerColor = YezdiColors.Accent.copy(alpha = 0.35f),
            disabledContentColor = YezdiColors.OnAccent.copy(alpha = 0.6f),
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
}

/** Full-width outlined button, for everything that isn't the one main action. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.small,
        // Lighter than the card outlines: in the sun, those are hard to see.
        border = BorderStroke(1.dp, YezdiColors.Muted.copy(alpha = 0.6f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = YezdiColors.Surface.copy(alpha = 0.72f),
            contentColor = YezdiColors.Text,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
}

/** Big buttons in two columns, for gloves. [onClick] gets the place in [labels]. */
@Composable
fun ButtonGrid(labels: List<String>, onClick: (Int) -> Unit) {
    labels.withIndex().chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((index, label) in row) {
                OutlinedButton(
                    onClick = { onClick(index) },
                    modifier = Modifier.weight(1f).height(60.dp),
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, YezdiColors.Accent.copy(alpha = 0.72f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = YezdiColors.Text, containerColor = YezdiColors.Surface),
                ) { Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
            }
        }
    }
}

/** Full-width text button, for the less likely choices. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick, modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = YezdiColors.Text, textAlign = TextAlign.Center)
    }
}

enum class BannerKind { Ok, Warn, Error }

/** Full-width status strip with a colored dot, shown under the top bar. */
@Composable
fun StatusBanner(text: String, kind: BannerKind, modifier: Modifier = Modifier) {
    val (fg, bg) = when (kind) {
        BannerKind.Ok -> YezdiColors.Ok to YezdiColors.Ok.copy(alpha = 0.14f)
        BannerKind.Warn -> YezdiColors.Warn to YezdiColors.WarnBg
        BannerKind.Error -> YezdiColors.Error to YezdiColors.ErrorBg
    }
    Row(
        modifier.fillMaxWidth().background(bg).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(fg, CircleShape))
        Spacer(Modifier.size(10.dp))
        Text(text, color = fg, style = MaterialTheme.typography.titleMedium)
    }
}

/** Asks before something is deleted for good. */
@Composable
fun ConfirmDelete(title: String, body: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YezdiColors.SurfaceHigh,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onDelete()
            }) { Text(stringResource(R.string.delete), color = YezdiColors.Error) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel), color = YezdiColors.Muted) } },
    )
}

/** Small, muted text for details. */
@Composable
fun Detail(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)

/** Amber notice box, e.g. for a missing setting. */
@Composable
fun NoticeBox(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .fillMaxWidth()
            .background(YezdiColors.WarnBg, MaterialTheme.shapes.small)
            .border(1.dp, YezdiColors.Warn.copy(alpha = 0.35f), MaterialTheme.shapes.small)
            .padding(14.dp),
        color = YezdiColors.Warn,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** Numbered step: accent-tinted circle with the number, text beside it. */
@Composable
fun NumberedStep(number: Int, text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(28.dp).background(YezdiColors.Accent.copy(alpha = 0.2f), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("$number", color = YezdiColors.Accent, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        Spacer(Modifier.size(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
fun isSideways(): Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

/** Where the camera and the phone's own buttons are when it lies sideways. */
@Composable
fun sideInsets(): WindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
