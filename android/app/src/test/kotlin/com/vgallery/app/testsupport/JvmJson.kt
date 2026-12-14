package org.json

/**
 * A minimal, JVM-only stand-in for Android's [org.json], just enough for the TeleDrive index
 * models to be unit-tested (`org.json` is part of the Android framework, so plain JVM tests
 * have none). It is not a general JSON library: it covers what `TelegramDriveModels.kt` uses.
 *
 * `src/test` is compiled together with `src/main` into one unit-test classpath, so this copy
 * shadows the framework stub there (returnDefaultValues keeps the stub from crashing plain JVM
 * tests that end up calling it, like the Robolectric ones).
 */
class JSONObject {

    private val values = LinkedHashMap<String, Any?>()

    constructor()

    constructor(raw: String) {
        val parsed = MiniJson.parse(raw)
        check(parsed is Map<*, *>) { "Not a JSON object: $raw" }
        parsed.forEach { (key, value) -> values[key.toString()] = value }
    }

    fun put(name: String, value: Any?): JSONObject {
        values[name] = when (value) {
            is JSONObject -> value.toMap()
            is JSONArray -> value.toList()
            JSONObject.NULL -> null
            else -> value
        }
        return this
    }

    // The primitive overloads the models call (Kotlin would otherwise box them into
    // put(String, Any?) and resolve differently against the real Android class).
    fun put(name: String, value: Boolean): JSONObject = put(name, value as Any?)
    fun put(name: String, value: Int): JSONObject = put(name, value as Any?)
    fun put(name: String, value: Long): JSONObject = put(name, value as Any?)
    fun put(name: String, value: Double): JSONObject = put(name, value as Any?)
    fun put(name: String, value: String): JSONObject = put(name, value as Any?)

    fun optString(name: String): String = when (val value = values[name]) {
        null -> ""
        is Double -> if (value % 1 == 0.0) value.toLong().toString() else value.toString()
        else -> value.toString()
    }

    fun optString(name: String, fallback: String): String = if (values.containsKey(name)) optString(name) else fallback

    fun optInt(name: String, fallback: Int = 0): Int =
        (values[name] as? Number)?.toInt() ?: optString(name).toIntOrNull() ?: fallback

    fun optLong(name: String, fallback: Long = 0L): Long =
        (values[name] as? Number)?.toLong() ?: optString(name).toLongOrNull() ?: fallback

    fun optBoolean(name: String, fallback: Boolean = false): Boolean =
        (values[name] as? Boolean) ?: fallback

    fun optJSONObject(name: String): JSONObject? = when (val value = values[name]) {
        is Map<*, *> -> JSONObject().also { obj ->
            value.forEach { (key, item) -> obj.put(key.toString(), item) }
        }
        else -> null
    }

    fun optJSONArray(name: String): JSONArray? = when (val value = values[name]) {
        is List<*> -> JSONArray(value)
        else -> null
    }

    fun isNull(name: String): Boolean = !values.containsKey(name) || values[name] == null

    fun keys(): Iterator<String> = values.keys.iterator()

    fun get(name: String): Any? =
        if (values.containsKey(name)) values[name] else throw JSONException("No value for $name")

    internal fun toMap(): Map<String, Any?> = values

    override fun toString(): String = MiniJson.write(toMap())

    companion object {
        /** The JSON null marker, like Android's (a real public static field there). */
        @JvmField
        val NULL: Any = object {
            override fun toString(): String = "null"
        }
    }
}

class JSONArray {

    private val items = mutableListOf<Any?>()

    constructor()

    constructor(collection: Collection<*>?) {
        collection?.forEach {
            items += when (it) {
                is JSONObject -> it.toMap()
                is JSONArray -> it.toList()
                else -> it
            }
        }
    }

    fun length(): Int = items.size

    fun optJSONObject(index: Int): JSONObject? = when (val value = items.getOrNull(index)) {
        is Map<*, *> -> JSONObject().also { obj ->
            value.forEach { (key, item) -> obj.put(key.toString(), item) }
        }
        else -> null
    }

    fun optString(index: Int): String = when (val value = items.getOrNull(index)) {
        null -> ""
        else -> value.toString()
    }

    internal fun toList(): List<Any?> = items

    override fun toString(): String = MiniJson.write(items)
}

class JSONException(message: String) : Exception(message)

/** Just enough JSON text ↔ value conversion for the index documents. */
internal object MiniJson {

    fun parse(text: String): Any? {
        val reader = Reader(text)
        reader.skipSpace()
        val value = reader.readValue()
        reader.skipSpace()
        check(reader.atEnd()) { "Trailing data in JSON" }
        return value
    }

    fun write(value: Any?): String = buildString { writeValue(value) }

    private fun StringBuilder.writeValue(value: Any?) {
        when (value) {
            null -> append("null")
            is String -> append(quote(value))
            is Boolean, is Int, is Long -> append(value.toString())
            is Double -> append(if (value % 1 == 0.0) value.toLong().toString() else value.toString())
            is Map<*, *> -> {
                append('{')
                var first = true
                value.forEach { (key, item) ->
                    if (!first) append(',')
                    first = false
                    append(quote(key.toString()))
                    append(':')
                    writeValue(item)
                }
                append('}')
            }
            is List<*> -> {
                append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) append(',')
                    writeValue(item)
                }
                append(']')
            }
            else -> append(quote(value.toString()))
        }
    }

    private fun quote(text: String): String = buildString {
        append('"')
        for (c in text) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    private class Reader(private val text: String) {
        private var at = 0

        fun atEnd(): Boolean = at >= text.length

        fun skipSpace() {
            while (at < text.length && text[at].isWhitespace()) at++
        }

        fun readValue(): Any? {
            skipSpace()
            if (atEnd()) throw JSONException("Unexpected end of JSON")
            return when (val c = text[at]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> {
                    if (c == '-' || c.isDigit()) readNumber() else throw JSONException("Unexpected '$c'")
                }
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val out = LinkedHashMap<String, Any?>()
            skipSpace()
            if (peek() == '}') { at++; return out }
            while (true) {
                skipSpace()
                val key = readString()
                skipSpace()
                expect(':')
                out[key] = readValue()
                skipSpace()
                when (val c = next()) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw JSONException("Unexpected '$c' in object")
                }
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val out = mutableListOf<Any?>()
            skipSpace()
            if (peek() == ']') { at++; return out }
            while (true) {
                out += readValue()
                skipSpace()
                when (val c = next()) {
                    ',' -> continue
                    ']' -> return out
                    else -> throw JSONException("Unexpected '$c' in array")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = next()
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> when (val escaped = next()) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            val hex = text.substring(at, at + 4)
                            at += 4
                            out.append(hex.toInt(16).toChar())
                        }
                        else -> throw JSONException("Bad escape '\\$escaped'")
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun readNumber(): Any {
            val start = at
            if (peek() == '-') at++
            while (!atEnd() && (text[at].isDigit() || text[at] in ".eE+-")) at++
            val raw = text.substring(start, at)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: throw JSONException("Bad number $raw")
        }

        private fun readLiteral(literal: String, value: Any?): Any? {
            if (!text.startsWith(literal, at)) throw JSONException("Expected $literal")
            at += literal.length
            return value
        }

        private fun expect(c: Char) {
            if (next() != c) throw JSONException("Expected '$c'")
        }

        private fun peek(): Char = if (atEnd()) throw JSONException("Unexpected end of JSON") else text[at]

        private fun next(): Char = peek().also { at++ }
    }
}
