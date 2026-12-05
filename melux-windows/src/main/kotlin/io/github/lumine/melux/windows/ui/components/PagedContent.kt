package io.github.lumine.melux.windows.ui.components

import androidx.compose.runtime.*
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.SourcePage
import io.github.lumine.melux.windows.ui.LocalBackdropRevision
import io.github.lumine.melux.windows.ui.describeFailure
import kotlinx.coroutines.CancellationException

/** Call inside a composition keyed by the source, query and filter. Leaving it cancels any page request. */
@Composable
internal fun <T> rememberPages(limit: Int = 30, load: suspend (PageRequest) -> SourcePage<T>): Pages<T> {
    val pages = remember { Pages<T>() }
    val revision = LocalBackdropRevision.current
    LaunchedEffect(pages.request) {
        try {
            val page = load(PageRequest(pages.items.size, limit, pages.cursor))
            pages.items = pages.items + page.items
            pages.hasMore = page.hasMore && (page.items.isNotEmpty() || page.nextCursor != pages.cursor)
            pages.cursor = page.nextCursor
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            pages.error = describeFailure(error)
        } finally {
            pages.loading = false
            revision.bump()
        }
    }
    return pages
}

internal class Pages<T> {
    var items by mutableStateOf(emptyList<T>())
    var cursor: String? = null
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var request by mutableIntStateOf(0)
        private set

    fun next() {
        if (loading || (error == null && !hasMore)) return
        error = null
        loading = true
        request++
    }
}

@Composable
internal fun <T> PageFooter(pages: Pages<T>, emptyMessage: String) {
    val error = pages.error
    when {
        error != null -> ErrorBlock(error, onRetry = pages::next)
        pages.items.isEmpty() && !pages.loading && !pages.hasMore -> EmptyBlock(emptyMessage)
        else -> LoadMoreRow(pages.hasMore, pages.loading, pages::next)
    }
}
