/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/news/ @ 525b6cf
package app.yumadesktop.ui.news

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.news.NewsController
import app.yumadesktop.news.NewsItem
import app.yumadesktop.online.Load
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.news_author_on_date
import app.yumadesktop.resources.news_empty_desc
import app.yumadesktop.resources.news_empty_title
import app.yumadesktop.resources.news_error_desc
import app.yumadesktop.resources.news_error_title
import app.yumadesktop.resources.news_important_badge
import app.yumadesktop.resources.news_no_results_desc
import app.yumadesktop.resources.news_no_results_title
import app.yumadesktop.resources.news_retry
import app.yumadesktop.resources.news_search_placeholder
import app.yumadesktop.ui.shell.reportsTextFocus
import app.yumadesktop.ui.yds.YumaEmptyState
import app.yumadesktop.ui.yds.YumaMood
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Null where there are no announcements (some tests). */
val LocalNews = staticCompositionLocalOf<NewsController?> { null }

private val ReadingWidth = 760.dp

fun newsDate(
    seconds: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String =
    DateTimeFormatter
        .ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(locale)
        .format(Instant.ofEpochSecond(seconds).atZone(zone))

/** The announcements whose title or author has [query] in it. */
fun searchNews(
    items: List<NewsItem>,
    query: String,
): List<NewsItem> {
    val wanted = query.trim()
    if (wanted.isEmpty()) return items
    return items.filter { it.title.contains(wanted, ignoreCase = true) || it.author.contains(wanted, ignoreCase = true) }
}

/** Every announcement. Looking at the list marks them all as read. */
@Composable
fun NewsScreen(onOpen: (NewsItem) -> Unit) {
    val news = LocalNews.current ?: return
    val state by news.feed.state.collectAsState()
    // Opening the page asks again after a failure.
    LaunchedEffect(news) { if (news.feed.state.value is Load.Failed) news.feed.load() }
    when (val now = state) {
        is Load.Loading -> Loading()
        is Load.Failed -> Failed(news.feed::load)
        is Load.Ready -> {
            LaunchedEffect(now.value) { news.markAllRead() }
            NewsList(now.value, onOpen)
        }
    }
}

@Composable
private fun NewsList(
    items: List<NewsItem>,
    onOpen: (NewsItem) -> Unit,
) {
    if (items.isEmpty()) {
        Message(stringResource(Res.string.news_empty_title), stringResource(Res.string.news_empty_desc), "news-empty")
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(items, query) { searchNews(items, query) }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        OutlinedTextField(
            query,
            { query = it },
            placeholder = { Text(stringResource(Res.string.news_search_placeholder)) },
            singleLine = true,
            modifier =
                Modifier
                    .widthIn(max = ReadingWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .reportsTextFocus()
                    .testTag("news-search"),
        )
        if (shown.isEmpty()) {
            Message(
                stringResource(Res.string.news_no_results_title),
                stringResource(Res.string.news_no_results_desc),
                "news-no-results",
            )
            return@Column
        }
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().testTag("news-list"),
        ) {
            items(shown, key = { it.stableKey }) { NewsCard(it) { onOpen(it) } }
        }
    }
}

@Composable
private fun NewsCard(
    item: NewsItem,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .widthIn(max = ReadingWidth)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(12.dp)
            .testTag("news-item"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item.imageUrls.firstOrNull { isWebAddress(it) }?.let { url ->
            AsyncImage(
                url,
                null,
                Modifier.size(104.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (item.important) ImportantBadge()
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.description.isNotBlank()) {
                Text(
                    item.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Byline(item)
        }
    }
}

@Composable
private fun ImportantBadge() {
    val colors = MaterialTheme.colorScheme
    Text(
        stringResource(Res.string.news_important_badge),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = colors.onPrimary,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(colors.primary).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun Byline(item: NewsItem) {
    Text(
        stringResource(Res.string.news_author_on_date, item.author, newsDate(item.timestamp)),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One announcement in full. */
@Composable
fun NewsArticleScreen(id: String) {
    val news = LocalNews.current ?: return
    val feed by news.feed.state.collectAsState()
    val item = (feed as? Load.Ready)?.value?.firstOrNull { it.id == id }
    val loader = remember(news, id) { news.article(id) }
    val state by loader.state.collectAsState()
    LaunchedEffect(loader) { if (loader.state.value is Load.Failed) loader.load() }
    when (val now = state) {
        is Load.Loading -> Loading()
        is Load.Failed -> Failed(loader::load)
        is Load.Ready ->
            LazyColumn(
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize().testTag("news-article"),
            ) {
                if (item != null) {
                    item(key = "byline") {
                        Box(Modifier.widthIn(max = ReadingWidth).fillMaxWidth()) { Byline(item) }
                    }
                    items(item.imageUrls.filter { isWebAddress(it) }, key = { it }) { url ->
                        AsyncImage(
                            url,
                            null,
                            Modifier.widthIn(max = ReadingWidth).fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Fit,
                        )
                    }
                }
                item(key = "text") { MarkdownText(now.value, Modifier.widthIn(max = ReadingWidth).fillMaxWidth()) }
            }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.testTag("news-loading"))
    }
}

@Composable
private fun Failed(retry: () -> Unit) {
    YumaEmptyState(
        title = stringResource(Res.string.news_error_title),
        subtitle = stringResource(Res.string.news_error_desc),
        mood = YumaMood.Stress,
        modifier = Modifier.fillMaxWidth().testTag("news-failed"),
        action = {
            TextButton(onClick = retry, modifier = Modifier.testTag("news-retry")) {
                Text(stringResource(Res.string.news_retry))
            }
        },
    )
}

@Composable
private fun Message(
    title: String,
    subtitle: String,
    testTag: String,
) {
    YumaEmptyState(title = title, subtitle = subtitle, modifier = Modifier.fillMaxWidth().testTag(testTag))
}
