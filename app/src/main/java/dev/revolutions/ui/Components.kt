package dev.revolutions.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

/**
 * Shared building blocks, so every list screen has the same edges, thumbnails and type.
 * Screens use these instead of styling their own rows.
 */
object Dimens {
    /** Left and right edge of screen content. */
    val screen = 16.dp
    /** Width of a video thumbnail in a list row. */
    val thumbnail = 120.dp
    /** Gap between a thumbnail and its text. */
    val thumbnailGap = 12.dp
}

/** A 16:9 video thumbnail with rounded corners. */
@Composable
fun Thumbnail(url: String?, modifier: Modifier = Modifier, width: Dp = Dimens.thumbnail) {
    AsyncImage(
        model = url, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = modifier.width(width).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

/** A round channel picture, or its first letter while there is none. */
@Composable
fun ChannelAvatar(url: String?, title: String, size: Dp, modifier: Modifier = Modifier) {
    if (url != null) {
        AsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        )
    } else {
        Surface(modifier.size(size), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    title.take(1).uppercase(),
                    style = if (size >= 56.dp) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/**
 * A list row: thumbnail, a title of up to two lines, and an optional second line.
 * Videos and tricks both use it, so the lists line up.
 */
@Composable
fun MediaRow(
    thumbnailUrl: String?,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shows the second line in the accent colour (a video's trick). */
    accentSubtitle: Boolean = false,
    /** A third, small line (e.g. "Unclassified"). */
    note: String? = null,
    dim: Boolean = false,
    /** Opens the row's options; rows keep their actions behind a long-press to stay uncluttered. */
    onLongClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier.fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick?.let { { haptics.performHapticFeedback(HapticFeedbackType.LongPress); it() } },
            )
            .padding(start = Dimens.screen, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (dim) 0.55f else 1f
        Thumbnail(thumbnailUrl, Modifier.alpha(alpha))
        Column(Modifier.weight(1f).padding(horizontal = Dimens.thumbnailGap).alpha(alpha)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (accentSubtitle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            note?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing()
    }
}

/** A rounded search box, the same on every screen. */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    /** Runs on the keyboard's search key; for searches that cost something (Sources). */
    onSearch: (() -> Unit)? = null,
    /** Replaces the clear button, e.g. with a progress spinner. */
    trailing: (@Composable () -> Unit)? = null,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = trailing ?: if (value.isNotEmpty()) {
            { IconButton(onClick = { onValueChange("") }) { Icon(Icons.Default.Close, "Clear") } }
        } else null,
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Done),
        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
    )
}

/**
 * A video's own favorite button: a heart, filled when it's a favorite. The same on every list row
 * and in the player, as on the web.
 */
@Composable
fun FavoriteButton(favorite: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color? = null) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            if (favorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
            if (favorite) "Remove from favorites" else "Add to favorites",
            tint = tint ?: if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The favorites filter, the same wherever a list can be narrowed to favorites. */
@Composable
fun FavoritesChip(selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text("Favorites") },
        leadingIcon = {
            Icon(if (selected) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(FilterChipDefaults.IconSize))
        },
    )
}

/** A heading over a group of rows. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = Dimens.screen, end = Dimens.screen, top = 16.dp, bottom = 8.dp),
    )
}

/**
 * A spinner (and a line of text) while a list is still being built, so a screen isn't blank.
 * Scrollable like [EmptyState], so pull-to-refresh still works around it.
 */
@Composable
fun LoadingState(text: String? = null) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(chromePadding())) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            if (text != null) {
                Spacer(Modifier.height(16.dp))
                Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A centred message for an empty list. Scrollable so pull-to-refresh still works around it. */
@Composable
fun EmptyState(text: String, action: (@Composable () -> Unit)? = null) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(chromePadding())) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) {
                Spacer(Modifier.height(16.dp))
                action()
            }
        }
    }
}

/**
 * Landscape on a phone or handheld: little height, so the home screen trades its bottom bar for
 * a side rail and puts the search box and view buttons on one row.
 */
@Composable
fun isLandscape(): Boolean =
    androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

/**
 * The search box and a tab's view buttons ([views], given the width to fill): stacked under a
 * "Filter By:" label in portrait, side by side in landscape.
 */
@Composable
fun SearchAndViews(query: String, onQuery: (String) -> Unit, views: @Composable (Modifier) -> Unit) {
    if (isLandscape()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.screen, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SearchField(query, onQuery, "Search", Modifier.weight(1f))
            views(Modifier.weight(1f))
        }
    } else {
        SearchField(query, onQuery, "Search", Modifier.padding(horizontal = Dimens.screen, vertical = 8.dp))
        Text(
            "Filter By:",
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.sp),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.screen + 4.dp, bottom = 4.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.screen)) { views(Modifier.weight(1f)) }
    }
}

/**
 * A drill-down page's top bar that slides away as [list] scrolls down and comes back on any
 * scroll up, but stays put when the list is too short to scroll (a drag there moves nothing).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun listScrollBehavior(list: androidx.compose.foundation.lazy.LazyListState): TopAppBarScrollBehavior =
    TopAppBarDefaults.enterAlwaysScrollBehavior(canScroll = { list.canScrollForward || list.canScrollBackward })
