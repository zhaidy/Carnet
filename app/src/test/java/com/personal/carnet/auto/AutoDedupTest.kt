package com.personal.carnet.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDedupTest {
    private val t0 = 1_800_000_000_000L
    private fun c(minutesLater: Int, note: String) = AutoDedup.Candidate(t0 + minutesLater * 60_000L, note)

    @Test
    fun 三分钟内同金额不管商户都算同一笔() {
        assertTrue(AutoDedup.isDuplicate(t0, "Toast Box", listOf(c(2, "别的店"))))
    }

    @Test
    fun 隔了十分钟更新成好看的商户名还是同一笔() {
        assertTrue(AutoDedup.isDuplicate(t0 + 10 * 60_000L, "Awfully Chocolate", listOf(c(0, "AWFULLY CHOCOLATE"))))
        assertTrue(AutoDedup.isDuplicate(t0 + 8 * 60_000L, "MR.DIY", listOf(c(0, "MR DIY - WECP"))))
    }

    @Test
    fun 隔了十分钟换了一家店是新的一笔() {
        assertFalse(AutoDedup.isDuplicate(t0 + 10 * 60_000L, "Toast Box", listOf(c(0, "Ya Kun"))))
    }

    @Test
    fun 同一家店隔了一个钟头是新的一笔() {
        assertFalse(AutoDedup.isDuplicate(t0 + 60 * 60_000L, "Awfully Chocolate", listOf(c(0, "Awfully Chocolate"))))
    }

    @Test
    fun 退款前缀不影响认商户() {
        assertTrue(AutoDedup.sameMerchant("退款 · Shopee", "SHOPEE SG"))
    }

    @Test
    fun 太短的名字要完全一样() {
        assertFalse(AutoDedup.sameMerchant("M1", "M1 Shop"))
        assertTrue(AutoDedup.sameMerchant("7-11", "7 11"))
    }

    @Test
    fun 旧通知重弹时按通知自己带的时间算() {
        val paid = t0
        val repostedAt = t0 + 30 * 60_000L
        assertEquals(paid, AutoDedup.eventTime(paid, repostedAt))
    }

    @Test
    fun 通知时间不对就用收到的时间() {
        assertEquals(t0, AutoDedup.eventTime(0, t0))
        assertEquals(t0, AutoDedup.eventTime(t0 + 10 * 60_000L, t0))
        assertEquals(t0, AutoDedup.eventTime(t0 - 5L * 24 * 60 * 60_000L, t0))
    }
}
