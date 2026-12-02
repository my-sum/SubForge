package com.subforge.app.engine.translate

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationPromptsTest {

    @Test
    fun parseBatchOutputStripsThinkTagsAndAlignsIndices() {
        val raw = """
            <think>Let me translate carefully...</think>
            [1] 混蛋，别碰我！
            [2] 闭嘴，快点过来。
            [3] 我真受够了这破事。
        """.trimIndent()

        val map = TranslationPrompts.parseBatchOutput(raw, expectedCount = 3)
        assertEquals(3, map.size)
        assertEquals("混蛋，别碰我！", map[1])
        assertEquals("闭嘴，快点过来。", map[2])
        assertEquals("我真受够了这破事。", map[3])
    }

    @Test
    fun parseBatchOutputFallbackWhenUnnumberedExactLineCount() {
        val raw = """
            第一句译文
            第二句译文
        """.trimIndent()

        val map = TranslationPrompts.parseBatchOutput(raw, expectedCount = 2)
        assertEquals("第一句译文", map[1])
        assertEquals("第二句译文", map[2])
    }
}
