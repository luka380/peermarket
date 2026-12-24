package io.github.luka380.peermarket.node.config

/** Reads `KEY=value` lines. Empty lines and lines starting with # are skipped, quotes around a value are removed. */
object EnvFile {
    fun parse(text: String): Map<String, String> =
        text.lineSequence()
            .map { it.trim() }
            .withIndex()
            .filter { (_, line) -> line.isNotEmpty() && !line.startsWith("#") }
            .associate { (index, line) ->
                val separator = line.indexOf('=')
                if (separator < 1) throw ConfigError("line ${index + 1} is not of the form KEY=value")
                line.substring(0, separator).trim() to unquote(line.substring(separator + 1).trim())
            }

    private fun unquote(value: String): String {
        val quoted = value.length >= 2 && value.first() == value.last() && value.first() in "\"'"
        return if (quoted) value.substring(1, value.length - 1) else value
    }
}
