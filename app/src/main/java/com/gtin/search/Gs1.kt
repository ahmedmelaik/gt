package com.gtin.search

/**
 * بيفك بيانات GS1 DataMatrix اللي على علب الأدوية:
 * (01) GTIN  (17) تاريخ الانتهاء YYMMDD  (10) التشغيلة  (21) الرقم التسلسلي
 * ولو الكود EAN-13 عادي بيحوّله لـ GTIN-14.
 */
object Gs1 {
    private const val GS = '\u001D'
    private val fixed = mapOf("00" to 18, "01" to 14, "02" to 14, "11" to 6, "13" to 6, "15" to 6, "16" to 6, "17" to 6)
    private val variable = setOf("10", "21", "240", "241", "30", "37", "710", "711", "712", "713", "714")

    fun parse(input: String): Map<String, String> {
        var s = input.trim()
        // شيل معرّف الرمز زي ]d2 أو ]C1 أو ]Q3
        if (s.startsWith("]") && s.length > 3) s = s.substring(3)
        s = s.trimStart(GS)

        // EAN-13 أو GTIN لوحده (أرقام بس)
        if (s.isNotEmpty() && s.length <= 14 && s.all { it.isDigit() }) {
            return mapOf("01" to s.padStart(14, '0'))
        }

        // صيغة مقروءة فيها أقواس: (01)0628...(17)270131
        if (s.contains('(')) {
            val out = mutableMapOf<String, String>()
            Regex("""\((\d{2,4})\)([^(]*)""").findAll(s).forEach { out[it.groupValues[1]] = it.groupValues[2].trim() }
            return out
        }

        val out = mutableMapOf<String, String>()
        var i = 0
        while (i < s.length) {
            if (s[i] == GS) { i++; continue }
            val ai2 = s.substring(i, minOf(i + 2, s.length))
            val ai3 = s.substring(i, minOf(i + 3, s.length))
            when {
                fixed.containsKey(ai2) -> {
                    val len = fixed.getValue(ai2)
                    val end = minOf(i + 2 + len, s.length)
                    out[ai2] = s.substring(i + 2, end)
                    i = end
                }
                variable.contains(ai3) || variable.contains(ai2) -> {
                    val ai = if (variable.contains(ai3)) ai3 else ai2
                    val start = i + ai.length
                    var end = s.indexOf(GS, start)
                    if (end == -1) end = s.length
                    out[ai] = s.substring(start, end)
                    i = end
                }
                else -> break // AI مش معروف، نوقف
            }
        }
        return out
    }
}
