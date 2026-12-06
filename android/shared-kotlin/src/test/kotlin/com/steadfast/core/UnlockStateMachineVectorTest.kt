package com.steadfast.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class UnlockStateMachineVectorTest {

    @Test
    fun passesAllSharedSpecVectors() {
        val candidates = listOf(
            File("../shared/unlock/unlock_spec_vectors.json"),
            File("../../shared/unlock/unlock_spec_vectors.json"),
            File("shared/unlock/unlock_spec_vectors.json")
        )
        val vectorFile = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate shared/unlock/unlock_spec_vectors.json from ${File(".").absolutePath}")

        @Suppress("UNCHECKED_CAST")
        val root = TinyJson.parse(vectorFile.readText()) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val cases = root["cases"] as List<Map<String, Any?>>

        for (caseMap in cases) {
            val name = caseMap["name"] as String
            @Suppress("UNCHECKED_CAST")
            val cfg = caseMap["initialConfig"] as Map<String, Any?>
            val sm = UnlockStateMachine(
                delayMs = (cfg["delayMs"] as Number).toLong(),
                windowMs = (cfg["windowMs"] as Number).toLong(),
                pauseCountdownOnHighRisk = cfg["pauseCountdownOnHighRisk"] as Boolean
            )
            @Suppress("UNCHECKED_CAST")
            val steps = caseMap["steps"] as List<Map<String, Any?>>
            for ((idx, step) in steps.withIndex()) {
                val sample = ClockSample(
                    wallMs = (step["wallMs"] as Number).toLong(),
                    monoMs = (step["monoMs"] as Number).toLong(),
                    netMs = (step["netMs"] as Number?)?.toLong()
                )
                val highRisk = (step["highRiskActive"] as Boolean?) ?: false
                var allowed: Boolean? = null

                when (val action = step["action"] as String) {
                    "CAN_LOOSEN" -> allowed = sm.canLoosen(sample, highRisk)
                    "APPLY_STRICT" -> allowed = sm.applyStrictDelay((step["newDelayMs"] as Number).toLong())
                    "REDUCE_DELAY" -> allowed = sm.reduceDelay(sample, (step["newDelayMs"] as Number).toLong(), highRisk)
                    "REQUEST_UNLOCK" -> sm.requestUnlock(sample, highRisk)
                    "CANCEL_UNLOCK" -> sm.cancelUnlock(sample)
                    "TICK" -> sm.tick(sample, highRisk)
                    else -> error("Unknown action: $action")
                }

                if ("expectAllowed" in step) {
                    assertEquals("$name step $idx allowed", step["expectAllowed"] as Boolean, allowed)
                }
                if ("expectState" in step) {
                    assertEquals("$name step $idx state", step["expectState"] as String, sm.state.name)
                }
                if ("expectRemainingMs" in step) {
                    assertEquals("$name step $idx remainingMs", (step["expectRemainingMs"] as Number).toLong(), sm.remainingMs)
                }
                if ("expectDelayMs" in step) {
                    assertEquals("$name step $idx delayMs", (step["expectDelayMs"] as Number).toLong(), sm.delayMs)
                }
            }
        }
    }

    /** Minimal zero-dependency JSON parser for reading shared test vectors in pure JVM tests. */
    private object TinyJson {
        fun parse(text: String): Any? = Parser(text).parseValue()

        private class Parser(private val s: String) {
            private var i = 0

            fun parseValue(): Any? {
                skipWs()
                return when (val c = s[i]) {
                    '{' -> parseObject()
                    '[' -> parseArray()
                    '"' -> parseString()
                    't', 'f' -> parseBoolean()
                    'n' -> { i += 4; null }
                    '-', in '0'..'9' -> parseNumber()
                    else -> error("Unexpected char '$c' at $i")
                }
            }

            private fun parseObject(): Map<String, Any?> {
                i++ // {
                val map = linkedMapOf<String, Any?>()
                skipWs()
                if (s[i] == '}') { i++; return map }
                while (true) {
                    skipWs()
                    val key = parseString()
                    skipWs()
                    require(s[i] == ':')
                    i++
                    map[key] = parseValue()
                    skipWs()
                    when (s[i]) {
                        ',' -> i++
                        '}' -> { i++; return map }
                        else -> error("Expected , or } at $i")
                    }
                }
            }

            private fun parseArray(): List<Any?> {
                i++ // [
                val list = mutableListOf<Any?>()
                skipWs()
                if (s[i] == ']') { i++; return list }
                while (true) {
                    list.add(parseValue())
                    skipWs()
                    when (s[i]) {
                        ',' -> i++
                        ']' -> { i++; return list }
                        else -> error("Expected , or ] at $i")
                    }
                }
            }

            private fun parseString(): String {
                require(s[i] == '"')
                i++
                val sb = StringBuilder()
                while (s[i] != '"') {
                    val c = s[i++]
                    if (c == '\\') {
                        val esc = s[i++]
                        sb.append(
                            when (esc) {
                                '"', '\\', '/' -> esc
                                'b' -> '\b'
                                'f' -> '\u000C'
                                'n' -> '\n'
                                'r' -> '\r'
                                't' -> '\t'
                                else -> esc
                            }
                        )
                    } else {
                        sb.append(c)
                    }
                }
                i++
                return sb.toString()
            }

            private fun parseBoolean(): Boolean {
                return if (s.startsWith("true", i)) {
                    i += 4; true
                } else {
                    i += 5; false
                }
            }

            private fun parseNumber(): Number {
                val start = i
                if (s[i] == '-') i++
                while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')) {
                    if ((s[i] == '+' || s[i] == '-') && i > start && s[i - 1] != 'e' && s[i - 1] != 'E') break
                    i++
                }
                val raw = s.substring(start, i)
                return if ('.' in raw || 'e' in raw || 'E' in raw) raw.toDouble() else raw.toLong()
            }

            private fun skipWs() {
                while (i < s.length && s[i].isWhitespace()) i++
            }
        }
    }
}
