package io.github.lumine.melux.playback.queue

import kotlin.random.Random

/** Repeat mode for queue traversal. */
enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

/**
 * Pure play-order calculation strategy supporting sequential order and Fisher-Yates shuffle
 * while preserving the currently playing item at position 0 of the shuffled order.
 */
object PlayOrderStrategy {
    fun sequential(size: Int): List<Int> =
        if (size <= 0) emptyList() else List(size) { it }

    /**
     * Generates a Fisher-Yates shuffled play order for [size] items.
     * If [anchorIndex] is in `0 until size`, it is pinned at order position 0 so enabling
     * shuffle never interrupts the active track.
     */
    fun shuffled(
        size: Int,
        anchorIndex: Int = -1,
        random: Random = Random.Default,
    ): List<Int> {
        if (size <= 0) return emptyList()
        if (size == 1) return listOf(0)

        val hasAnchor = anchorIndex in 0 until size
        val pool = ArrayList<Int>(if (hasAnchor) size - 1 else size)
        for (i in 0 until size) {
            if (!hasAnchor || i != anchorIndex) {
                pool.add(i)
            }
        }
        // Standard Fisher-Yates shuffle
        for (i in pool.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = pool[i]
            pool[i] = pool[j]
            pool[j] = tmp
        }
        return if (hasAnchor) {
            ArrayList<Int>(size).apply {
                add(anchorIndex)
                addAll(pool)
            }
        } else {
            pool
        }
    }

    /**
     * Inserts [count] new consecutive item indices starting at [insertAt] into an existing
     * play-order list, shifting indices `>= insertAt` up by [count] and splicing the new
     * indices right after [insertOrderAfter] (or at the end if negative).
     */
    fun onInsert(
        existingOrder: List<Int>,
        insertAt: Int,
        count: Int,
        insertOrderAfter: Int = -1,
    ): List<Int> {
        if (count <= 0) return existingOrder
        val shifted = existingOrder.map { idx -> if (idx >= insertAt) idx + count else idx }
        val added = List(count) { offset -> insertAt + offset }
        val splicePos = if (insertOrderAfter in shifted.indices) insertOrderAfter + 1 else shifted.size
        return buildList(shifted.size + count) {
            addAll(shifted.subList(0, splicePos))
            addAll(added)
            addAll(shifted.subList(splicePos, shifted.size))
        }
    }

    /** Removes [removedIndex] from [existingOrder] and decrements indices above it. */
    fun onRemove(existingOrder: List<Int>, removedIndex: Int): List<Int> =
        existingOrder.mapNotNull { idx ->
            when {
                idx == removedIndex -> null
                idx > removedIndex -> idx - 1
                else -> idx
            }
        }

    /** Remaps indices inside [existingOrder] when an item moves from [fromIndex] to [toIndex]. */
    fun onMove(existingOrder: List<Int>, fromIndex: Int, toIndex: Int): List<Int> {
        if (fromIndex == toIndex) return existingOrder
        return existingOrder.map { idx ->
            when {
                idx == fromIndex -> toIndex
                fromIndex < toIndex && idx in (fromIndex + 1)..toIndex -> idx - 1
                toIndex < fromIndex && idx in toIndex until fromIndex -> idx + 1
                else -> idx
            }
        }
    }
}
