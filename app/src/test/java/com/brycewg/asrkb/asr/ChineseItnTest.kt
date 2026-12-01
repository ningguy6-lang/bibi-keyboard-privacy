// Modified for the independent BiBi Keyboard Privacy edition.
// 中文规则 ITN 的 JVM 回归测试。
package com.brycewg.asrkb.asr

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class ChineseItnTest {
    @Test
    fun parsesTensRangeExpression() {
        assertEquals("34~35", ChineseItnRanges.parseRange("三十四五"))
    }

    @Test
    fun normalizesMeasurementsFromTenToNinetyNine() {
        val digits = "零一二三四五六七八九"
        for (value in 10..99) {
            val tens = if (value < 20) "" else digits[value / 10].toString()
            val ones = if (value % 10 == 0) "" else digits[value % 10].toString()
            for (unit in listOf("毫米", "厘米", "公分", "公里")) {
                val spoken = "${tens}十${ones}${unit}"
                assertEquals(spoken, "$value$unit", ChineseItn.normalize(spoken))
            }
        }
    }

    @Test
    fun normalizesRegressionCasesFromReview() {
        val cases = listOf(
            "一千五元" to "1500元",
            "一万三" to "13000",
            "10点十分" to "10:10",
            "2024年五月三日" to "2024年5月3日",
            "三台电脑" to "3台电脑",
            "两辆车" to "2辆车",
            "五岁" to "5岁",
            "十匹马" to "10匹马",
            "十头牛" to "10头牛",
            "十公里" to "10公里",
            "一千问" to "1000问",
            "气温为负十五度" to "气温为-15度",
            "纠正五个错误" to "纠正5个错误",
            "一万二千五元" to "12500元",
            "一万二千零五元" to "12005元"
        )

        cases.forEach { (input, expected) ->
            assertEquals(input, expected, ChineseItn.normalize(input))
        }
    }

    @Test
    fun normalizesChineseItnReferenceCases() {
        val cases = loadChineseItnReferenceCases()
        val failures = cases.mapNotNull { (input, expected) ->
            val actual = ChineseItn.normalize(input)
            if (actual == expected) null else "input=[$input]\nexpected=[$expected]\nactual=[$actual]"
        }

        if (failures.isNotEmpty()) {
            fail("Chinese-ITN reference mismatches: ${failures.size}/${cases.size}\n" + failures.take(80).joinToString("\n\n"))
        }
    }

    @Test
    fun preservesProtectedExpressions() {
        val cases = listOf(
            "不管三七二十一",
            "九九八十一难",
            "一点一滴",
            "仅一个多月的时间里",
            "一共有多少人",
            "十三五规划期间获得了十几万和几十万甚至二十几万的投资",
            "他是一个千万富翁",
            "你可千万别这样",
            "我要去看看这万千世界",
            "这里有一点地方不是太对",
            "千问",
            "但是我有一点百思不得其解"
        )

        cases.forEach { input ->
            assertEquals(input, input, ChineseItn.normalize(input))
        }
    }

    private fun loadChineseItnReferenceCases(): List<Pair<String, String>> {
        val fixture = requireNotNull(javaClass.getResourceAsStream("/chinese-itn-synthetic.txt"))
        val bundled = fixture.bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val additional = System.getenv("CHINESE_ITN_REFERENCE_FILE")
            ?.let { file -> File(file).readLines(Charsets.UTF_8).filter { it.trimEnd().indexOf(" -> ") > 0 } }
            .orEmpty()
        return (bundled + additional)
            .asSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .map { line ->
                val separator = " -> "
                val index = line.indexOf(separator)
                require(index > 0) { "Malformed Chinese ITN test case" }
                line.substring(0, index) to line.substring(index + separator.length).trimEnd()
            }
            .toList()
            .also { require(it.isNotEmpty()) }
    }
}
