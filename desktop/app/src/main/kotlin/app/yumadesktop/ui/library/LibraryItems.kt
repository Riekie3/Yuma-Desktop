/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.YdsDimens
import app.yumadesktop.ui.yds.YdsGridItem
import app.yumadesktop.ui.yds.coverShape
import org.jetbrains.compose.resources.DrawableResource

/** How a library list is drawn. The names are Android's. */
enum class LibraryViewType { LIST, GRID }

/** One line of a library list: a thing to open, or the title of the part below it. */
sealed interface LibraryLine {
    val key: String

    class Title(
        override val key: String,
        val text: String,
    ) : LibraryLine

    /** [menu] draws the row or card inside its right-click menu. */
    class Entry(
        override val key: String,
        val title: String,
        val detail: String,
        val picture: String?,
        val icon: DrawableResource,
        val testTag: String,
        val onClick: () -> Unit,
        val round: Boolean = false,
        val menu: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ) : LibraryLine
}

/** The albums, artists or playlists of the library, as rows or as cards. [testTag] names the list. */
@Composable
fun LibraryItems(
    testTag: String,
    view: LibraryViewType,
    lines: List<LibraryLine>,
) {
    if (view == LibraryViewType.LIST) {
        ListWithScrollbar(testTag, remember(testTag) { LazyListState() }) {
            items(lines, key = { it.key }) { line ->
                when (line) {
                    is LibraryLine.Title -> SectionTitle(line.text)
                    is LibraryLine.Entry ->
                        line.menu {
                            CollectionRow(
                                title = line.title,
                                detail = line.detail,
                                picture = line.picture,
                                icon = line.icon,
                                testTag = line.testTag,
                                onClick = line.onClick,
                                round = line.round,
                            )
                        }
                }
            }
        }
        return
    }
    val state = remember(testTag) { LazyGridState() }
    val width = YdsDimens.GridThumbnailHeight
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(width + 16.dp),
            state = state,
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxSize().padding(end = 12.dp).testTag("$testTag-grid"),
        ) {
            items(
                lines,
                key = { it.key },
                span = { line -> GridItemSpan(if (line is LibraryLine.Title) maxLineSpan else 1) },
            ) { line ->
                when (line) {
                    is LibraryLine.Title -> SectionTitle(line.text)
                    is LibraryLine.Entry ->
                        line.menu {
                            YdsGridItem(
                                title = line.title,
                                subtitle = line.detail,
                                modifier = Modifier.testTag(line.testTag),
                                thumbnailWidth = width,
                                onClick = line.onClick,
                            ) {
                                Cover(
                                    line.picture,
                                    width,
                                    shape =
                                        if (line.round) CircleShape else coverShape(radius = YdsDimens.GridThumbnailCornerRadius),
                                    placeholder = line.icon,
                                )
                            }
                        }
                }
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(state),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = LocalYumaColors.current.textSecondary,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp).testTag("library-section"),
    )
}
