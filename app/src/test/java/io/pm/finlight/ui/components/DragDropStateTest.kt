package io.pm.finlight.ui.components

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.geometry.Offset
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DragDropStateTest {
    private data class FakeItem(
        override val index: Int,
        override val key: Any,
        override val offset: Int,
        override val size: Int,
    ) : LazyListItemInfo {
        override val contentType: Any? = null
    }

    private fun createState(
        items: List<FakeItem>,
        pinnedIndices: Set<Int>,
        viewportStart: Int = 0,
        viewportEnd: Int = 500,
        moves: MutableList<Pair<Int, Int>> = mutableListOf(),
    ): DragDropState {
        val layoutInfo =
            mockk<LazyListLayoutInfo>(relaxed = true) {
                every { visibleItemsInfo } returns items
                every { viewportStartOffset } returns viewportStart
                every { viewportEndOffset } returns viewportEnd
            }
        val listState =
            mockk<LazyListState>(relaxed = true) {
                every { this@mockk.layoutInfo } returns layoutInfo
            }
        return DragDropState(
            lazyListState = listState,
            pinnedIndices = pinnedIndices,
            onMove = { from, to -> moves.add(from to to) },
        )
    }

    @Test
    fun `pinnedIndices blocks dragging index 0 and allows dragging non-pinned indices`() {
        val items =
            listOf(
                FakeItem(0, "hero", offset = 0, size = 100),
                FakeItem(1, "card1", offset = 100, size = 100),
                FakeItem(2, "card2", offset = 200, size = 100),
            )
        val moves = mutableListOf<Pair<Int, Int>>()
        val state = createState(items, pinnedIndices = setOf(0), moves = moves)

        // Attempting to drag index 0 is blocked
        state.onDragStart(Offset(0f, 50f))
        assertNull(state.draggingItemKey)

        // Dragging index 1 onto index 0 is blocked, onto index 2 succeeds
        state.onDragStart(Offset(0f, 150f))
        assertEquals("card1", state.draggingItemKey)

        state.onDrag(Offset(0f, -100f))
        assertEquals(emptyList<Pair<Int, Int>>(), moves)

        state.onDrag(Offset(0f, 200f))
        assertEquals(listOf(1 to 2), moves)
    }

    @Test
    fun `empty pinnedIndices allows dragging index 0 and applies translation compensation`() {
        val items =
            listOf(
                FakeItem(0, "acc_1", offset = 0, size = 100),
                FakeItem(1, "acc_2", offset = 100, size = 100),
            )
        val moves = mutableListOf<Pair<Int, Int>>()
        val state = createState(items, pinnedIndices = emptySet(), moves = moves)

        state.onDragStart(Offset(0f, 40f))
        assertEquals("acc_1", state.draggingItemKey)

        state.onDrag(Offset(0f, 110f))
        assertEquals(listOf(0 to 1), moves)
        // 110f - (100 - 0) = 10f translation compensation
        assertEquals(10f, state.draggingItemTranslationY, 0.01f)

        state.onDragEnd()
        assertNull(state.draggingItemKey)
        assertEquals(0f, state.draggingItemTranslationY, 0.01f)
    }

    @Test
    fun `checkForOverScroll returns scroll deltas at top and bottom viewport boundaries`() {
        val items =
            listOf(
                FakeItem(0, "acc_1", offset = 0, size = 100),
                FakeItem(1, "acc_2", offset = 420, size = 100),
            )
        val state = createState(items, pinnedIndices = emptySet(), viewportStart = 0, viewportEnd = 500)

        // Not dragging -> 0f
        assertEquals(0f, state.checkForOverScroll(), 0.01f)

        // Dragging item 1 past viewportEnd (420 + 100 = 520 > 500) -> +40f
        state.onDragStart(Offset(0f, 450f))
        assertEquals(40f, state.checkForOverScroll(), 0.01f)

        // Dragging item 0 above viewportStart (0 + (-20) < 0) -> -40f
        state.onDragEnd()
        state.onDragStart(Offset(0f, 50f))
        state.onDrag(Offset(0f, -20f))
        assertEquals(-40f, state.checkForOverScroll(), 0.01f)

        // Within viewport -> 0f
        state.onDrag(Offset(0f, 30f))
        assertEquals(0f, state.checkForOverScroll(), 0.01f)
    }
}
