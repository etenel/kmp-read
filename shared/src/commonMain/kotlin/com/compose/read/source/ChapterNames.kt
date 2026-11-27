package com.compose.read.source

/** Chinese chapter numerals and Arabic numerals share one canonical index. */
internal fun chapterOrdinal(title: String): Long? {
    val value = Regex("第\\s*([0-9零〇一二两三四五六七八九十百千万]+)\\s*[章节回集]").find(title)?.groupValues?.get(1)
        ?: title.trim().takeIf { it.matches(Regex("[0-9零〇一二两三四五六七八九十百千万]+")) } ?: return null
    value.toLongOrNull()?.let { return it }
    val digits = mapOf('零' to 0L, '〇' to 0L, '一' to 1L, '二' to 2L, '两' to 2L, '三' to 3L, '四' to 4L, '五' to 5L, '六' to 6L, '七' to 7L, '八' to 8L, '九' to 9L)
    if (value.all { it in digits }) return value.map { digits.getValue(it) }.joinToString("").toLongOrNull()
    var total = 0L; var section = 0L; var number = 0L
    for (c in value) {
        val digit = digits[c]
        if (digit != null) { number = digit; continue }
        val unit = when (c) { '十' -> 10L; '百' -> 100L; '千' -> 1000L; '万' -> 10000L; else -> return null }
        if (unit == 10000L) { total += (section + number).coerceAtLeast(1) * unit; section = 0; number = 0 }
        else { section += number.coerceAtLeast(1) * unit; number = 0 }
    }
    return total + section + number
}
