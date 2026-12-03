package com.voiceclaude.app

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class ClickCounterTest {
    private lateinit var scheduler: FakeScheduler
    private val results = mutableListOf<Int>()
    private lateinit var counter: ClickCounter

    @Before
    fun setUp() {
        scheduler = FakeScheduler()
        results.clear()
        counter = ClickCounter(scheduler, 450) { results += it }
    }

    @Test
    fun singleTapIsReportedAfterTheWindow() {
        counter.click()
        scheduler.advance(449)
        assertEquals(emptyList<Int>(), results)
        scheduler.advance(1)
        assertEquals(listOf(1), results)
    }

    @Test
    fun doubleTapCountsAsTwo() {
        counter.click()
        scheduler.advance(200)
        counter.click()
        scheduler.advance(500)
        assertEquals(listOf(2), results)
    }

    @Test
    fun tripleTapIsReportedImmediately() {
        counter.click()
        counter.click()
        counter.click()
        assertEquals(listOf(3), results)
        scheduler.advance(1_000)
        assertEquals(listOf(3), results)
    }

    @Test
    fun separateTapsAreCountedSeparately() {
        counter.click()
        scheduler.advance(600)
        counter.click()
        scheduler.advance(600)
        assertEquals(listOf(1, 1), results)
    }
}
