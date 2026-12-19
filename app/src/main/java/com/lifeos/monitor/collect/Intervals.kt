package com.lifeos.monitor.collect

/** Pure interval helpers (unit-tested). An interval is longArrayOf(startMs, endMs). */
object Iv {
    fun merge(list: List<LongArray>, gap: Long = 0): List<LongArray> {
        if (list.isEmpty()) return emptyList()
        val s = list.sortedBy { it[0] }
        val out = ArrayList<LongArray>()
        var cur = s[0].clone()
        for (i in 1 until s.size) {
            val n = s[i]
            if (n[0] - cur[1] <= gap) { if (n[1] > cur[1]) cur[1] = n[1] } else { out.add(cur); cur = n.clone() }
        }
        out.add(cur)
        return out
    }
    fun clip(a: LongArray, from: Long, to: Long): LongArray? {
        val s = maxOf(a[0], from); val e = minOf(a[1], to)
        return if (e > s) longArrayOf(s, e) else null
    }
    fun sum(list: List<LongArray>, from: Long, to: Long): Long {
        var t = 0L
        for (a in list) { val c = clip(a, from, to); if (c != null) t += c[1] - c[0] }
        return t
    }
}
