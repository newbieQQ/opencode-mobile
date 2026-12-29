package ai.opencode.feature.session

import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.AppTheme
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.feature.session.SessionFeature.Action
import ai.opencode.feature.session.SessionFeature.State
import ai.opencode.feature.transcript.R
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val WordmarkWidth = 1432f
private const val WordmarkHeight = 320f

@Composable
internal fun DraftActivityHeader(store: StoreOf<State, Action>, identity: State.TaskIdentity, room: Dp) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(room), contentAlignment = Alignment.Center) {
        val logo = maxWidth * (WordmarkHeight / WordmarkWidth)
        if (room < logo + 16.dp) return@BoxWithConstraints
        val caption = with(LocalDensity.current) { OpenCodeTextStyles.caption1.lineHeight.toDp() } + 8.dp
        val space = room - logo - caption - 16.dp
        val gap = if (space < 110.dp) 12.dp else 26.dp
        val weeks = (maxWidth.value / if (space < 110.dp) 9 else 11).toInt().coerceIn(1, DraftActivity.maxWeeks)
        val grid = minOf((maxWidth + 2.dp) / weeks * 7 - 2.dp, space - gap)
        val fits = maxWidth >= 172.dp && grid >= 47.dp
        val covered by store.observe { it.isTranscriptCovered }
        val activity by store.observe { it.draftActivity }
        if (fits && !covered) {
            DisposableEffect(store, identity) {
                store.send(Action.DraftActivityVisible(identity, true))
                onDispose { store.send(Action.DraftActivityVisible(identity, false)) }
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            DraftWordmark(logo)
            if (fits) {
                val current = activity?.takeIf { it.identity == identity }
                if (current?.steps == null) {
                    Spacer(Modifier.height(grid + caption))
                } else {
                    val calendar = remember(current, weeks) { current.calendar(weeks) }
                    DraftCalendar(calendar, weeks, grid)
                }
            }
        }
    }
}

@Composable
private fun DraftCalendar(calendar: DraftActivity.Calendar, weeks: Int, height: Dp) {
    val colors = OpenCodeTheme.colors
    val shades = remember(colors) {
        val empty = colors.variant.surfaceStrong.color
        if (colors.isDark) listOf(empty, Color(0xFF1C3E66), Color(0xFF225EA1), Color(0xFF3488DA), Color(0xFF79BDFF))
        else listOf(empty, Color(0xFFCEE5FF), Color(0xFF88BFFF), Color(0xFF478FF0), Color(0xFF1A5CC8))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.fillMaxWidth().height(height).testTag("draft-activity")) {
            val gap = 2.dp.toPx()
            val x = (size.width + gap) / weeks
            val y = (size.height + gap) / 7
            val cell = Size(x - gap, y - gap)
            val radius = CornerRadius(2.dp.toPx())
            calendar.levels.forEachIndexed { index, level ->
                drawRoundRect(shades[level], Offset(index / 7 * x, index % 7 * y), cell, radius)
            }
        }
        val locale = LocalConfiguration.current.locales[0]
        val days = remember(locale, calendar.levels.size) {
            MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).format(Measure(calendar.levels.size, MeasureUnit.DAY))
        }
        val calls = pluralStringResource(R.plurals.transcript_activity_model_calls, calendar.total, calendar.total)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOf(days, calls).joinToString(" · "),
                style = OpenCodeTextStyles.caption1,
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (weeks >= 30) {
                Canvas(Modifier.padding(start = 8.dp).size(56.dp, 8.dp)) {
                    shades.forEachIndexed { i, color ->
                        drawRoundRect(color, Offset(i * 12.dp.toPx(), 0f), Size(size.height, size.height), CornerRadius(2.dp.toPx()))
                    }
                }
            }
        }
    }
}

// Occupied columns of the reflected silhouette on a 124-column grid, from the baseline down.
private val reflection = listOf(
    listOf(0..3, 24..27, 47..50, 65..85, 100..123),
    listOf(0..3, 24..27, 47..50, 65..87, 100..123),
    listOf(0..3, 24..27, 47..50, 65..88, 100..123),
    listOf(0..3, 24..27, 47..50, 65..68, 85..89, 100..103),
    listOf(0..3, 12..15, 24..27, 47..50, 65..68, 86..89, 100..103),
    listOf(0..3, 11..16, 24..27, 47..50, 65..68, 86..89, 100..103),
)
private val reflectionAlpha = floatArrayOf(.35f, .28f, .21f, .14f, .085f, .035f)

@Composable
private fun DraftWordmark(height: Dp) {
    val dark = OpenCodeTheme.colors.isDark
    val blue = if (dark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val my = remember {
        PathParser().parsePathString(
            "M0 234V18Q0 2 16 2H54L161 109L268 2H306Q322 2 322 18V234H274V65L161 178L48 65V234Z" +
                "M406 2H472L562 92L652 2H718L586 134V234H538V134Z",
        ).toPath()
    }
    val oc = remember {
        PathParser().parsePathString(
            "M840 0H1022Q1038 0 1038 16V146C1038 206 1008 236 948 236H766Q750 236 750 220V90C750 30 780 0 840 0Z" +
                "M844 44C812 44 798 58 798 90V192H944C976 192 990 178 990 146V44Z" +
                "M1240 0H1360V44H1244C1212 44 1198 58 1198 90V192H1432V236H1166Q1150 236 1150 220V90C1150 30 1180 0 1240 0Z",
        ).toPath().apply { fillType = PathFillType.EvenOdd }
    }
    // Inset the white fill on light surfaces to keep the outside edges aligned with the grid.
    val insetOC = if (dark) null else remember {
        PathParser().parsePathString(
            "M840 12H1022Q1026 12 1026 16V146C1026 199 1001 224 948 224H766Q762 224 762 220V90C762 37 787 12 840 12Z" +
                "M844 32C805 32 786 51 786 90V204H944C983 204 1002 185 1002 146V32Z" +
                "M1240 12H1348V32H1244C1205 32 1186 51 1186 90V204H1420V224H1166Q1162 224 1162 220V90C1162 37 1187 12 1240 12Z",
        ).toPath().apply { fillType = PathFillType.EvenOdd }
    }
    Canvas(Modifier.fillMaxWidth().height(height).testTag("draft-wordmark").semantics { contentDescription = AppTheme.Myoc.title }) {
        val scale = size.width / WordmarkWidth
        withTransform({ scale(scale, scale, Offset.Zero) }) {
            drawPath(my, blue)
            drawPath(oc, if (dark) Color.White else blue)
            if (insetOC != null) drawPath(insetOC, Color.White)
            drawRoundRect(blue, Offset(1388f, 0f), Size(44f, 44f), CornerRadius(8f))
            val pitch = WordmarkWidth / 124f
            reflection.forEachIndexed { row, spans ->
                val side = pitch * (.9f - .093f * row)
                val inset = (pitch - side) / 2
                val y = 246f + row * pitch + inset
                for (span in spans) for (col in span) {
                    val ink = if (dark && col >= 65) Color.White else blue
                    drawRoundRect(ink, Offset(col * pitch + inset, y), Size(side, side), CornerRadius(side * .16f), alpha = reflectionAlpha[row])
                }
            }
        }
    }
}
