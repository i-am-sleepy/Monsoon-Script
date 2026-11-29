package com.monsoonscript.vault

/**
 * E1.29: a small JSON reader in pure Kotlin (no org.json), so the credential-transfer rules ([CxfImport]) can be tested on a plain JVM like the CSV reader.
 * Objects come back as `Map<String, Any?>` (in file order), arrays as `List<Any?>`, numbers as Long or Double, plus String, Boolean and null.
 * Strict enough for machine-made JSON: anything else (a stray character, an unclosed bracket, text after the value, nesting deeper than [MAX_DEPTH]) is a [JsonException].
 */
internal object MiniJson {
    class JsonException(message: String) : Exception(message)

    const val MAX_DEPTH = 64

    fun parse(text: String): Any? {
        val reader = Reader(if (text.startsWith("﻿")) text.substring(1) else text)
        reader.skipSpace()
        val value = reader.value(0)
        reader.skipSpace()
        if (!reader.atEnd()) throw JsonException("Unexpected text after the end of the data")
        return value
    }

    private class Reader(private val s: String) {
        private var i = 0

        fun atEnd() = i >= s.length

        fun skipSpace() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw JsonException("The data is nested too deeply")
            if (atEnd()) throw JsonException("The data ends too early")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else throw JsonException("Unexpected character '$c' at $i")
            }
        }

        private fun word(w: String, v: Any?): Any? {
            if (!s.startsWith(w, i)) throw JsonException("Unexpected text at $i")
            i += w.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            i++ // {
            skipSpace()
            if (peek() == '}') {
                i++
                return map
            }
            while (true) {
                skipSpace()
                if (peek() != '"') throw JsonException("A name in quotes was expected at $i")
                val key = string()
                skipSpace()
                if (peek() != ':') throw JsonException("A ':' was expected at $i")
                i++
                skipSpace()
                map[key] = value(depth + 1)
                skipSpace()
                when (peek()) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return map
                    }
                    else -> throw JsonException("A ',' or '}' was expected at $i")
                }
            }
        }

        private fun array(depth: Int): List<Any?> {
            val list = ArrayList<Any?>()
            i++ // [
            skipSpace()
            if (peek() == ']') {
                i++
                return list
            }
            while (true) {
                skipSpace()
                list.add(value(depth + 1))
                skipSpace()
                when (peek()) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return list
                    }
                    else -> throw JsonException("A ',' or ']' was expected at $i")
                }
            }
        }

        private fun string(): String {
            i++ // opening quote
            val out = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonException("A text in quotes is not closed")
                val c = s[i++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        if (atEnd()) throw JsonException("A text in quotes is not closed")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> out.append(e)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw JsonException("A \\u escape is cut off")
                                val code = s.substring(i, i + 4).toIntOrNull(16) ?: throw JsonException("A \\u escape is not valid at $i")
                                out.append(code.toChar())
                                i += 4
                            }
                            else -> throw JsonException("Unknown escape \\$e at ${i - 1}")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun number(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i] in '0'..'9' || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')) i++
            val text = s.substring(start, i)
            return text.toLongOrNull() ?: text.toDoubleOrNull() ?: throw JsonException("Not a number at $start")
        }

        private fun peek(): Char = if (atEnd()) throw JsonException("The data ends too early") else s[i]
    }
}
