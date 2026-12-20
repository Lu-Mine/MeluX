package io.github.lumine.melux.playback.queue

import io.github.lumine.melux.core.model.SourceArtist
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueueSnapshotTest {

    private fun track(id: String): Track = Track(
        ref = TrackRef("netease", id),
        title = "Track $id",
        artists = listOf(SourceArtist("Artist $id")),
        durationMs = 180_000L,
    )

    private val tracks5 = (1..5).map { track("t$it") }

    @Test
    fun `setQueue initializes sequential order and start index`() {
        val q = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 2)
        assertEquals(5, q.size)
        assertEquals(2, q.currentIndex)
        assertEquals("t3", q.currentTrack?.ref?.trackId)
        assertEquals(listOf(0, 1, 2, 3, 4), q.order)
        assertEquals(listOf("t4", "t5"), q.upNextItems.map { it.track.ref.trackId })
    }

    @Test
    fun `next and previous respect repeat OFF ALL and ONE`() {
        val qOff = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 4, repeatMode = RepeatMode.OFF)
        assertNull(qOff.peekNextItem(manual = false))
        assertEquals(4, qOff.next(manual = false).currentIndex)
        assertEquals(3, qOff.previous().currentIndex)

        val qAtStart = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 0, repeatMode = RepeatMode.OFF)
        assertNull(qAtStart.peekPreviousItem())
        assertEquals(0, qAtStart.previous().currentIndex)

        val qAll = qOff.setRepeatMode(RepeatMode.ALL)
        assertEquals(0, qAll.next(manual = false).currentIndex)
        assertEquals(4, qAll.jumpTo(0).previous().currentIndex)

        val qOne = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 1, repeatMode = RepeatMode.ONE)
        // Auto-advance repeats current track
        assertEquals(1, qOne.next(manual = false).currentIndex)
        // Manual skip advances to next track
        assertEquals(2, qOne.next(manual = true).currentIndex)
    }

    @Test
    fun `cycleRepeat transitions OFF to ALL to ONE to OFF`() {
        val q0 = QueueSnapshot.EMPTY
        assertEquals(RepeatMode.OFF, q0.repeatMode)
        val q1 = q0.cycleRepeat()
        assertEquals(RepeatMode.ALL, q1.repeatMode)
        val q2 = q1.cycleRepeat()
        assertEquals(RepeatMode.ONE, q2.repeatMode)
        val q3 = q2.cycleRepeat()
        assertEquals(RepeatMode.OFF, q3.repeatMode)
    }

    @Test
    fun `toggleShuffle pins current item at order position 0 and unshuffle restores sequential`() {
        val base = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 3)
        val shuffled = base.toggleShuffle(Random(42L))

        assertTrue(shuffled.shuffleEnabled)
        assertEquals(3, shuffled.currentIndex)
        assertEquals(3, shuffled.order.first())
        assertEquals(0, shuffled.currentOrderPosition)
        assertEquals(tracks5.indices.toSet(), shuffled.order.toSet())

        // Deterministic for same seed
        val shuffledAgain = base.toggleShuffle(Random(42L))
        assertEquals(shuffled.order, shuffledAgain.order)

        val unshuffled = shuffled.toggleShuffle()
        assertFalse(unshuffled.shuffleEnabled)
        assertEquals(3, unshuffled.currentIndex)
        assertEquals(listOf(0, 1, 2, 3, 4), unshuffled.order)
    }

    @Test
    fun `enqueueNext and append preserve current item and unique uids`() {
        val base = QueueSnapshot.EMPTY.setQueue(tracks5.take(3), startIndex = 1)
        val inserted = base.enqueueNext(track("tX"))
        assertEquals(4, inserted.size)
        assertEquals(1, inserted.currentIndex)
        assertEquals("t2", inserted.currentTrack?.ref?.trackId)
        assertEquals("tX", inserted.peekNextItem()?.track?.ref?.trackId)

        val appended = inserted.append(track("t2")) // duplicate track allowed with distinct uid
        assertEquals(5, appended.size)
        assertEquals("t2", appended.items.last().track.ref.trackId)
        assertNotEquals(appended.items[1].uid, appended.items.last().uid)
    }

    @Test
    fun `enqueueNext works cleanly when shuffle is enabled`() {
        val shuffled = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 2, shuffle = true, random = Random(7L))
        val updated = shuffled.enqueueNext(track("tNext"))
        assertEquals("t3", updated.currentTrack?.ref?.trackId)
        assertEquals("tNext", updated.peekNextItem()?.track?.ref?.trackId)
    }

    @Test
    fun `removeAt updates currentIndex when removing before current at current and after current`() {
        val base = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 2)

        // Remove before current -> currentIndex shifts left by 1, same track stays active
        val removedBefore = base.removeAt(0)
        assertEquals(4, removedBefore.size)
        assertEquals(1, removedBefore.currentIndex)
        assertEquals("t3", removedBefore.currentTrack?.ref?.trackId)

        // Remove after current -> currentIndex unchanged
        val removedAfter = base.removeAt(4)
        assertEquals(4, removedAfter.size)
        assertEquals(2, removedAfter.currentIndex)
        assertEquals("t3", removedAfter.currentTrack?.ref?.trackId)

        // Remove current -> advances to successor at same slot
        val removedCurrent = base.removeAt(2)
        assertEquals(4, removedCurrent.size)
        assertEquals(2, removedCurrent.currentIndex)
        assertEquals("t4", removedCurrent.currentTrack?.ref?.trackId)

        // Remove last remaining -> clears queue
        val single = QueueSnapshot.EMPTY.setQueue(listOf(track("only")))
        val empty = single.removeAt(0)
        assertTrue(empty.isEmpty)
        assertEquals(-1, empty.currentIndex)
        assertNull(empty.currentTrack)
    }

    @Test
    fun `move updates currentIndex and shuffled order indices consistently`() {
        val base = QueueSnapshot.EMPTY.setQueue(tracks5, startIndex = 2) // t3 active
        val movedActive = base.move(2, 4)
        assertEquals(4, movedActive.currentIndex)
        assertEquals("t3", movedActive.currentTrack?.ref?.trackId)
        assertEquals(listOf("t1", "t2", "t4", "t5", "t3"), movedActive.items.map { it.track.ref.trackId })

        val movedAcross = base.move(0, 3) // t1 moves past active t3 -> t3 shifts from 2 to 1
        assertEquals(1, movedAcross.currentIndex)
        assertEquals("t3", movedAcross.currentTrack?.ref?.trackId)

        val shuffled = base.toggleShuffle(Random(99L))
        val expectedOrderIds = shuffled.orderedItems.map { it.track.ref.trackId }
        val movedShuffled = shuffled.move(1, 4)
        assertEquals("t3", movedShuffled.currentTrack?.ref?.trackId)
        assertEquals(expectedOrderIds, movedShuffled.orderedItems.map { it.track.ref.trackId })
    }

    @Test
    fun `clear empties items while preserving shuffle and repeat settings`() {
        val q = QueueSnapshot.EMPTY
            .setQueue(tracks5, startIndex = 1, shuffle = true, repeatMode = RepeatMode.ALL, random = Random(1L))
            .clear()
        assertTrue(q.isEmpty)
        assertEquals(-1, q.currentIndex)
        assertTrue(q.shuffleEnabled)
        assertEquals(RepeatMode.ALL, q.repeatMode)
    }
}
