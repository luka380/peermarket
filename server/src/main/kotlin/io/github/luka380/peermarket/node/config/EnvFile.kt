package io.github.luka380.peermarket.node.config

import java.nio.file.Files
import java.nio.file.Path

object EnvFile {

    fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        text.lineSequence().forEachIndexed { idx, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val eq = line.indexOf('=')
            require(eq > 0) { "invalid .env line ${idx + 1}: \"$raw\"" }
            val key = line.substring(0, eq).trim()
            require(key.isNotEmpty()) { "empty key on line ${idx + 1}" }
            val rawVal = line.substring(eq + 1).trim()
            out[key] = stripQuotes(rawVal)
        }
        return out
    }

    fun parseFile(path: Path): Map<String, String> {
        require(Files.exists(path)) { ".env file not found: $path" }
        return parse(Files.readString(path))
    }

    private fun stripQuotes(s: String): String {
        if (s.length >= 2) {
            val a = s.first(); val b = s.last()
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'')) {
                return s.substring(1, s.length - 1)
            }
        }
        return s
    }
}
