package net.jejer.hipda.feature.common

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import net.jejer.hipda.R
import net.jejer.hipda.data.favorite.FavoriteCacheSnapshot
import net.jejer.hipda.data.favorite.FavoriteKind
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme

internal val LocalThreadRelations = compositionLocalOf<FavoriteCacheSnapshot?> { null }
private val MarkSize = Placeholder(14.sp, 14.sp, PlaceholderVerticalAlign.TextCenter)

/** Preserve the original annotated title (including matches) and the existing pin. */
@Composable
internal fun ThreadTitle(
    tid: String?,
    title: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    rowBackground: Color = MaterialTheme.colorScheme.background,
    maxLines: Int = 2,
    omit: FavoriteKind? = null,
    pin: Map<String, InlineTextContent> = emptyMap(),
) {
    val snapshot = LocalThreadRelations.current
    val star = snapshot != null && tid != null && omit != FavoriteKind.FAVORITE && tid in snapshot.favoriteTids
    val heart = snapshot != null && tid != null && omit != FavoriteKind.ATTENTION && tid in snapshot.attentionTids
    if (!star && !heart && pin.isEmpty()) {
        Text(title, modifier, color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        return
    }
    val tint = if (HiTheme.state.eInkMode) HiEInkTokens.InkBlack else MaterialTheme.colorScheme.contentAccentOn(rowBackground)
    val favorite = stringResource(R.string.thread_mark_favorite)
    val attention = stringResource(R.string.thread_mark_attention)
    val inline = remember(pin, star, heart, tint, favorite, attention) {
        buildMap {
            putAll(pin)
            if (star) put("star", InlineTextContent(MarkSize) {
                Icon(Icons.Rounded.Star, favorite, Modifier.fillMaxSize(), tint)
            })
            if (heart) put("heart", InlineTextContent(MarkSize) {
                Icon(HiTopBarIcons.AttentionFilled, attention, Modifier.fillMaxSize(), tint)
            })
        }
    }
    val marked = remember(title, inline) {
        buildAnnotatedString {
            inline.keys.forEach { appendInlineContent(it, " ") }
            append('\u00a0')
            append(title)
        }
    }
    Text(marked, modifier, color, style = style, inlineContent = inline, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}
