package com.personal.carnet.auto

import kotlin.math.abs

/**
 * 自动记账查重：同一个账户、同样金额的账里，哪些算是同一笔付款。
 *
 * 钱包先用卡组织给的商户名发一条通知（AWFULLY CHOCOLATE、MR DIY - WECP），
 * 过一阵再更新成好看的名字（Awfully Chocolate、MR.DIY）。更新有时隔好几分钟，
 * 光看「前后 3 分钟」认不出来，所以商户名像同一家的，放宽到前后 30 分钟。
 */
object AutoDedup {
    const val CLOSE_MILLIS = 3 * 60_000L
    const val SAME_MERCHANT_MILLIS = 30 * 60_000L

    data class Candidate(val timeMillis: Long, val note: String)

    fun isDuplicate(timeMillis: Long, merchant: String, candidates: List<Candidate>): Boolean =
        candidates.any { c ->
            val gap = abs(c.timeMillis - timeMillis)
            gap <= CLOSE_MILLIS || (gap <= SAME_MERCHANT_MILLIS && sameMerchant(c.note, merchant))
        }

    /** 只比字母和数字、不分大小写，一个是另一个开头的那段就算同一家 */
    fun sameMerchant(a: String, b: String): Boolean {
        val x = normalize(a)
        val y = normalize(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (minOf(x.length, y.length) < 3) return x == y
        return x.startsWith(y) || y.startsWith(x)
    }

    private fun normalize(s: String): String =
        s.removePrefix("退款 · ").lowercase().filter { it.isLetterOrDigit() }
}
