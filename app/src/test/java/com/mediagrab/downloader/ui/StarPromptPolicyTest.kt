package com.mediagrab.downloader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 JVM JUnit4 单测：只触碰 StarPromptState / StarPromptPolicy（不触碰 android.* 与 Compose）。
 */
class StarPromptPolicyTest {

    private val dayMs = 24L * 60 * 60 * 1000
    private val t0 = 1_700_000_000_000L

    /** 通过策略本身模拟「连续成功 3 次、在 atMs 首次弹窗」后的状态。 */
    private fun shownAtThird(atMs: Long = t0): StarPromptState {
        var s = StarPromptState()
        repeat(StarPromptPolicy.FIRST_SHOW_AT) { i ->
            val (next, show) = StarPromptPolicy.onSuccess(s, atMs)
            if (i < StarPromptPolicy.FIRST_SHOW_AT - 1) assertFalse(show) else assertTrue(show)
            s = next
        }
        return s
    }

    // ── 常量与默认值 ──

    @Test fun constantsMatchAgreedPlan() {
        assertEquals(3, StarPromptPolicy.FIRST_SHOW_AT)
        assertEquals(10, StarPromptPolicy.RESHOW_EVERY_SUCCESSES)
        assertEquals(3L * 24 * 60 * 60 * 1000, StarPromptPolicy.RESHOW_EVERY_MS)
        assertEquals(259_200_000L, StarPromptPolicy.RESHOW_EVERY_MS)
    }

    @Test fun defaultStateIsEmpty() {
        val s = StarPromptState()
        assertEquals(0, s.successCount)
        assertEquals(0L, s.lastShownAtMs)
        assertEquals(0, s.lastShownSuccessCount)
        assertFalse(s.shownOnce)
        assertFalse(s.dismissedForever)
    }

    // ── 首次弹窗：第 1/2 次不弹，第 3 次弹 ──

    @Test fun firstAndSecondSuccessDoNotShow() {
        val (s1, show1) = StarPromptPolicy.onSuccess(StarPromptState(), t0)
        assertFalse(show1)
        assertEquals(1, s1.successCount)
        assertFalse(s1.shownOnce)
        assertEquals(0L, s1.lastShownAtMs)
        assertEquals(0, s1.lastShownSuccessCount)
        assertFalse(s1.dismissedForever)

        val (s2, show2) = StarPromptPolicy.onSuccess(s1, t0 + 1_000L)
        assertFalse(show2)
        assertEquals(2, s2.successCount)
        assertFalse(s2.shownOnce)
        assertEquals(0L, s2.lastShownAtMs)
        assertEquals(0, s2.lastShownSuccessCount)
    }

    @Test fun thirdSuccessShowsAndUpdatesState() {
        var state = StarPromptState()
        repeat(2) { state = StarPromptPolicy.onSuccess(state, t0).first }

        val now = t0 + 5_000L
        val (next, shouldShow) = StarPromptPolicy.onSuccess(state, now)
        assertTrue(shouldShow)
        assertTrue(next.shownOnce)
        assertEquals(3, next.successCount)
        assertEquals(now, next.lastShownAtMs)
        assertEquals(3, next.lastShownSuccessCount)
        assertFalse(next.dismissedForever)
    }

    // ── 弹过后同一天内：增量 1..9 不弹，+10 弹 ──

    @Test fun incrementsOneToNineDoNotShow() {
        var state = shownAtThird()
        for (i in 1..9) {
            val (next, show) = StarPromptPolicy.onSuccess(state, t0 + i * 1_000L)
            assertFalse("增量 $i 不应弹窗", show)
            assertEquals(3 + i, next.successCount)
            assertEquals(t0, next.lastShownAtMs)
            assertEquals(3, next.lastShownSuccessCount)
            assertTrue(next.shownOnce)
            state = next
        }
    }

    @Test fun tenthIncrementShowsAgain() {
        var state = shownAtThird()
        repeat(9) { state = StarPromptPolicy.onSuccess(state, t0 + 1_000L).first }
        assertEquals(12, state.successCount)

        val now = t0 + 2_000L
        val (next, show) = StarPromptPolicy.onSuccess(state, now)
        assertTrue(show)
        assertEquals(13, next.successCount)
        assertEquals(now, next.lastShownAtMs)
        assertEquals(13, next.lastShownSuccessCount)
        assertTrue(next.shownOnce)
    }

    @Test fun successCountRuleResetsAfterEachShow() {
        var state = shownAtThird()
        // 第一次重弹：count 4..13，第 10 次增量（count=13）弹
        repeat(10) { state = StarPromptPolicy.onSuccess(state, t0 + 1_000L).first }
        assertEquals(13, state.successCount)
        assertEquals(13, state.lastShownSuccessCount)

        // 重置后 +9 不弹
        repeat(9) { state = StarPromptPolicy.onSuccess(state, t0 + 2_000L).first }
        assertEquals(22, state.successCount)
        assertEquals(13, state.lastShownSuccessCount)

        // 再 +1（累计 +10）才弹
        val (next, show) = StarPromptPolicy.onSuccess(state, t0 + 3_000L)
        assertTrue(show)
        assertEquals(23, next.successCount)
        assertEquals(23, next.lastShownSuccessCount)
        assertEquals(t0 + 3_000L, next.lastShownAtMs)
    }

    // ── 时间阈值：距上次 ≥3 天，下一次成功即弹（即使增量不足 10） ──

    @Test fun justBeforeThreeDaysDoesNotShow() {
        val shown = shownAtThird()
        val now = t0 + StarPromptPolicy.RESHOW_EVERY_MS - 1
        val (next, show) = StarPromptPolicy.onSuccess(shown, now)
        assertFalse(show)
        assertEquals(4, next.successCount)
        assertEquals(t0, next.lastShownAtMs)
        assertEquals(3, next.lastShownSuccessCount)
    }

    @Test fun exactlyThreeDaysShowsEvenWithSingleIncrement() {
        val shown = shownAtThird()
        val now = t0 + StarPromptPolicy.RESHOW_EVERY_MS
        val (next, show) = StarPromptPolicy.onSuccess(shown, now)
        assertTrue(show)
        assertEquals(4, next.successCount)
        assertEquals(now, next.lastShownAtMs)
        assertEquals(4, next.lastShownSuccessCount)
        assertTrue(next.shownOnce)
    }

    @Test fun moreThanThreeDaysShowsWithSmallIncrement() {
        val shown = shownAtThird()
        val now = t0 + 10 * dayMs
        val (next, show) = StarPromptPolicy.onSuccess(shown, now)
        assertTrue(show)
        assertEquals(4, next.successCount)
        assertEquals(now, next.lastShownAtMs)
        assertEquals(4, next.lastShownSuccessCount)
    }

    @Test fun reshowResetsBothWindows() {
        val shown = shownAtThird()
        val t1 = t0 + StarPromptPolicy.RESHOW_EVERY_MS
        val (afterSecondShow, show2) = StarPromptPolicy.onSuccess(shown, t1)
        assertTrue(show2)
        assertEquals(4, afterSecondShow.successCount)

        // 距第二次弹窗 2 天且仅 +1 → 不弹
        val t2 = t1 + 2 * dayMs
        val (s1, show3) = StarPromptPolicy.onSuccess(afterSecondShow, t2)
        assertFalse(show3)
        assertEquals(5, s1.successCount)
        assertEquals(t1, s1.lastShownAtMs)

        // 距第二次弹窗恰好 3 天 → 再弹
        val t3 = t1 + StarPromptPolicy.RESHOW_EVERY_MS
        val (s2, show4) = StarPromptPolicy.onSuccess(s1, t3)
        assertTrue(show4)
        assertEquals(6, s2.successCount)
        assertEquals(t3, s2.lastShownAtMs)
        assertEquals(6, s2.lastShownSuccessCount)
    }

    // ── 时钟回拨 ──

    @Test fun clockRollbackDoesNotShowOrCrash() {
        val shown = shownAtThird()
        val rolledBack = t0 - 10 * dayMs
        val (next, show) = StarPromptPolicy.onSuccess(shown, rolledBack)
        assertFalse(show)
        assertEquals(4, next.successCount)
        assertEquals(t0, next.lastShownAtMs)
        assertEquals(3, next.lastShownSuccessCount)

        // 极端回拨到 0 也不弹、不崩
        val (atZero, showZero) = StarPromptPolicy.onSuccess(shown, 0L)
        assertFalse(showZero)
        assertEquals(t0, atZero.lastShownAtMs)
        assertEquals(3, atZero.lastShownSuccessCount)
    }

    @Test fun successCountRuleStillWorksDuringClockRollback() {
        var state = shownAtThird()
        val rolledBack = t0 - dayMs
        repeat(9) { state = StarPromptPolicy.onSuccess(state, rolledBack).first }
        assertEquals(12, state.successCount)

        val (next, show) = StarPromptPolicy.onSuccess(state, rolledBack)
        assertTrue(show)
        assertEquals(13, next.successCount)
        // 靠次数触发时，以本次 nowMs 重新计时
        assertEquals(rolledBack, next.lastShownAtMs)
        assertEquals(13, next.lastShownSuccessCount)
    }

    // ── dismissedForever ──

    @Test fun dismissedForeverNeverShowsAndStillCounts() {
        var state = StarPromptState(dismissedForever = true)
        var now = t0
        for (i in 1..50) {
            val (next, show) = StarPromptPolicy.onSuccess(state, now)
            assertFalse("永久关闭后第 $i 次成功不应弹窗", show)
            assertEquals(i, next.successCount)
            assertTrue(next.dismissedForever)
            assertFalse(next.shownOnce)
            assertEquals(0L, next.lastShownAtMs)
            assertEquals(0, next.lastShownSuccessCount)
            state = next
            now += StarPromptPolicy.RESHOW_EVERY_MS + 1
        }
    }

    @Test fun dismissedForeverBeforeFirstShowNeverShows() {
        // 首次弹窗前（successCount=2）点「不再提示」：第 3 次不弹
        val state = StarPromptState(successCount = 2, dismissedForever = true)
        val (third, showAtThird) = StarPromptPolicy.onSuccess(state, t0)
        assertFalse(showAtThird)
        assertEquals(3, third.successCount)
        assertFalse(third.shownOnce)
        assertEquals(0L, third.lastShownAtMs)
        assertEquals(0, third.lastShownSuccessCount)

        // 后续再成功且过了很久也永不弹，计数照常增长
        val (fourth, showAtFourth) = StarPromptPolicy.onSuccess(third, t0 + 365 * dayMs)
        assertFalse(showAtFourth)
        assertEquals(4, fourth.successCount)
        assertTrue(fourth.dismissedForever)
    }

    @Test fun dismissedForeverAfterShownStopsReshow() {
        val dismissed = shownAtThird().copy(dismissedForever = true)
        // 即使满足 +10 次增量与 3 天时间条件，也不弹
        val (next, show) = StarPromptPolicy.onSuccess(dismissed, t0 + 30 * dayMs)
        assertFalse(show)
        assertEquals(4, next.successCount)
        assertEquals(t0, next.lastShownAtMs)
        assertEquals(3, next.lastShownSuccessCount)
        assertTrue(next.shownOnce)
        assertTrue(next.dismissedForever)
    }

    // ── 计数不重复：每次 onSuccess 只 +1，弹窗事件本身不额外计数 ──

    @Test fun eachSuccessIncrementsExactlyOnceEvenWhenShowing() {
        var state = StarPromptState()
        var showCount = 0
        for (call in 1..25) {
            val (next, show) = StarPromptPolicy.onSuccess(state, t0 + (call - 1) * 1_000L)
            if (show) showCount++
            assertEquals("第 $call 次调用后计数应恰好 +1", call, next.successCount)
            assertEquals(state.successCount + 1, next.successCount)
            state = next
        }
        assertEquals(25, state.successCount)
        // 第 3 次首次弹；第 13 次（+10）、第 23 次（+10）各再弹一次：共 3 次，无重复
        assertEquals(3, showCount)
        assertEquals(23, state.lastShownSuccessCount)
        assertEquals(t0 + 22 * 1_000L, state.lastShownAtMs)
    }

    @Test fun showingDoesNotMutateInputState() {
        val before = StarPromptState(successCount = 2)
        val (next, show) = StarPromptPolicy.onSuccess(before, t0)
        assertTrue(show)
        // data class 不可变：入参保持原样，新状态独立
        assertEquals(2, before.successCount)
        assertFalse(before.shownOnce)
        assertEquals(0L, before.lastShownAtMs)
        assertEquals(0, before.lastShownSuccessCount)
        assertEquals(3, next.successCount)
        assertTrue(next.shownOnce)
    }
}
