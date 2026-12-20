package io.github.lumine.melux.playback.queue

import io.github.lumine.melux.core.model.Track
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** One entry in the playback queue with a unique identity so duplicate tracks remain distinct. */
data class QueueItem(
    val uid: String,
    val track: Track,
)

/**
 * Pure, immutable unidirectional playback queue state machine.
 *
 * Replaces upstream's mutable queue manager with deterministic value transformations.
 */
data class QueueSnapshot(
    val items: List<QueueItem> = emptyList(),
    val currentIndex: Int = -1,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val order: List<Int> = emptyList(),
) {
    init {
        if (items.isEmpty()) {
            require(currentIndex == -1) { "Empty queue must have currentIndex == -1" }
            require(order.isEmpty()) { "Empty queue must have empty order" }
        } else {
            require(currentIndex in items.indices) {
                "currentIndex $currentIndex out of bounds for size ${items.size}"
            }
            require(order.size == items.size) {
                "order size ${order.size} does not match items size ${items.size}"
            }
        }
    }

    val isEmpty: Boolean get() = items.isEmpty()
    val size: Int get() = items.size
    val currentItem: QueueItem? get() = items.getOrNull(currentIndex)
    val currentTrack: Track? get() = currentItem?.track

    /** Current position within [order], or -1 if empty. */
    val currentOrderPosition: Int
        get() = if (currentIndex < 0) -1 else order.indexOf(currentIndex)

    /** Items in active playback order (sequential or shuffled). */
    val orderedItems: List<QueueItem>
        get() = order.map { items[it] }

    /** Upcoming items after the current play-order position. */
    val upNextItems: List<QueueItem>
        get() {
            val pos = currentOrderPosition
            if (pos < 0 || pos >= order.lastIndex) return emptyList()
            return order.subList(pos + 1, order.size).map { items[it] }
        }

    val hasNext: Boolean
        get() = peekNextItemIndex(manual = false) != null

    val hasPrevious: Boolean
        get() = peekPreviousItemIndex() != null

    /**
     * Resolves the item index of the next track without mutating state.
     * - When [manual] is false and [repeatMode] is [RepeatMode.ONE], returns [currentIndex].
     * - When at end of [order] and [repeatMode] is [RepeatMode.ALL], wraps to `order.first()`.
     * - Returns `null` if queue is empty or at the end with [RepeatMode.OFF].
     */
    fun peekNextItemIndex(manual: Boolean = false): Int? {
        if (items.isEmpty() || currentIndex !in items.indices) return null
        if (!manual && repeatMode == RepeatMode.ONE) return currentIndex
        val pos = currentOrderPosition
        if (pos < 0) return null
        return when {
            pos + 1 < order.size -> order[pos + 1]
            repeatMode == RepeatMode.ALL -> order.first()
            else -> null
        }
    }

    fun peekNextItem(manual: Boolean = false): QueueItem? =
        peekNextItemIndex(manual)?.let { items[it] }

    fun peekPreviousItemIndex(): Int? {
        if (items.isEmpty() || currentIndex !in items.indices) return null
        val pos = currentOrderPosition
        if (pos < 0) return null
        return when {
            pos - 1 >= 0 -> order[pos - 1]
            repeatMode == RepeatMode.ALL -> order.last()
            else -> null
        }
    }

    fun peekPreviousItem(): QueueItem? =
        peekPreviousItemIndex()?.let { items[it] }

    fun setQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        shuffle: Boolean = this.shuffleEnabled,
        repeatMode: RepeatMode = this.repeatMode,
        random: Random = Random.Default,
    ): QueueSnapshot {
        if (tracks.isEmpty()) {
            return QueueSnapshot(
                items = emptyList(),
                currentIndex = -1,
                shuffleEnabled = shuffle,
                repeatMode = repeatMode,
                order = emptyList(),
            )
        }
        val clampedStart = startIndex.coerceIn(tracks.indices)
        val newItems = tracks.map { QueueItem(nextUid(), it) }
        val newOrder = if (shuffle) {
            PlayOrderStrategy.shuffled(newItems.size, anchorIndex = clampedStart, random = random)
        } else {
            PlayOrderStrategy.sequential(newItems.size)
        }
        return QueueSnapshot(
            items = newItems,
            currentIndex = clampedStart,
            shuffleEnabled = shuffle,
            repeatMode = repeatMode,
            order = newOrder,
        )
    }

    fun enqueueNext(track: Track): QueueSnapshot = enqueueNext(listOf(track))

    fun enqueueNext(tracks: List<Track>): QueueSnapshot {
        if (tracks.isEmpty()) return this
        if (items.isEmpty()) return setQueue(tracks, startIndex = 0)

        val insertAt = currentIndex + 1
        val newQueueItems = tracks.map { QueueItem(nextUid(), it) }
        val updatedItems = buildList(items.size + newQueueItems.size) {
            addAll(items.subList(0, insertAt))
            addAll(newQueueItems)
            addAll(items.subList(insertAt, items.size))
        }
        val updatedOrder = if (shuffleEnabled) {
            PlayOrderStrategy.onInsert(
                existingOrder = order,
                insertAt = insertAt,
                count = newQueueItems.size,
                insertOrderAfter = currentOrderPosition,
            )
        } else {
            PlayOrderStrategy.sequential(updatedItems.size)
        }
        return copy(items = updatedItems, order = updatedOrder)
    }

    fun append(track: Track): QueueSnapshot = append(listOf(track))

    fun append(tracks: List<Track>): QueueSnapshot {
        if (tracks.isEmpty()) return this
        if (items.isEmpty()) return setQueue(tracks, startIndex = 0)

        val insertAt = items.size
        val newQueueItems = tracks.map { QueueItem(nextUid(), it) }
        val updatedItems = items + newQueueItems
        val updatedOrder = if (shuffleEnabled) {
            PlayOrderStrategy.onInsert(
                existingOrder = order,
                insertAt = insertAt,
                count = newQueueItems.size,
                insertOrderAfter = -1,
            )
        } else {
            PlayOrderStrategy.sequential(updatedItems.size)
        }
        return copy(items = updatedItems, order = updatedOrder)
    }

    fun removeAt(index: Int): QueueSnapshot {
        if (index !in items.indices) return this
        if (items.size == 1) return clear()

        val oldOrderPos = currentOrderPosition
        val updatedItems = items.toMutableList().apply { removeAt(index) }
        val updatedOrder = if (shuffleEnabled) {
            PlayOrderStrategy.onRemove(order, index)
        } else {
            PlayOrderStrategy.sequential(updatedItems.size)
        }

        val updatedCurrentIndex = when {
            index < currentIndex -> currentIndex - 1
            index > currentIndex -> currentIndex
            else -> {
                // Removed the active item: pick the item now sitting at the same play-order slot
                val nextOrderPos = oldOrderPos.coerceIn(0, updatedOrder.lastIndex)
                updatedOrder[nextOrderPos]
            }
        }
        return copy(
            items = updatedItems,
            currentIndex = updatedCurrentIndex,
            order = updatedOrder,
        )
    }

    fun move(fromIndex: Int, toIndex: Int): QueueSnapshot {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) {
            return this
        }
        val updatedItems = items.toMutableList().apply {
            val moved = removeAt(fromIndex)
            add(toIndex, moved)
        }
        val updatedCurrent = when {
            currentIndex == fromIndex -> toIndex
            fromIndex < toIndex && currentIndex in (fromIndex + 1)..toIndex -> currentIndex - 1
            toIndex < fromIndex && currentIndex in toIndex until fromIndex -> currentIndex + 1
            else -> currentIndex
        }
        val updatedOrder = if (shuffleEnabled) {
            PlayOrderStrategy.onMove(order, fromIndex, toIndex)
        } else {
            PlayOrderStrategy.sequential(updatedItems.size)
        }
        return copy(
            items = updatedItems,
            currentIndex = updatedCurrent,
            order = updatedOrder,
        )
    }

    fun jumpTo(index: Int): QueueSnapshot {
        if (index !in items.indices) return this
        return copy(currentIndex = index)
    }

    fun next(manual: Boolean = false): QueueSnapshot {
        val nextIdx = peekNextItemIndex(manual) ?: return this
        return copy(currentIndex = nextIdx)
    }

    fun previous(): QueueSnapshot {
        val prevIdx = peekPreviousItemIndex() ?: return this
        return copy(currentIndex = prevIdx)
    }

    fun toggleShuffle(random: Random = Random.Default): QueueSnapshot {
        val nextShuffle = !shuffleEnabled
        val newOrder = if (items.isEmpty()) {
            emptyList()
        } else if (nextShuffle) {
            PlayOrderStrategy.shuffled(items.size, anchorIndex = currentIndex, random = random)
        } else {
            PlayOrderStrategy.sequential(items.size)
        }
        return copy(shuffleEnabled = nextShuffle, order = newOrder)
    }

    fun cycleRepeat(): QueueSnapshot {
        val nextMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        return copy(repeatMode = nextMode)
    }

    fun setRepeatMode(mode: RepeatMode): QueueSnapshot = copy(repeatMode = mode)

    fun clear(): QueueSnapshot = QueueSnapshot(
        items = emptyList(),
        currentIndex = -1,
        shuffleEnabled = shuffleEnabled,
        repeatMode = repeatMode,
        order = emptyList(),
    )

    companion object {
        val EMPTY = QueueSnapshot()

        private val uidCounter = AtomicLong(0L)

        private fun nextUid(): String = "q-${uidCounter.incrementAndGet()}"
    }
}
