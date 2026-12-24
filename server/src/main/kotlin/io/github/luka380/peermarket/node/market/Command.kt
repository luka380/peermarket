package io.github.luka380.peermarket.node.market

sealed interface Command {
    data class ListItem(val itemId: String?, val name: String, val qty: Int) : Command
    data class Search(val name: String) : Command
    data class Subscribe(val host: String, val port: Int) : Command
    data class Buy(val itemId: String, val qty: Int) : Command
    data object Stop : Command
    data class Set(val key: String, val value: String) : Command
    data class Get(val key: String?) : Command
    data class Unknown(val line: String, val reason: String) : Command
}

object CommandParser {

    fun parse(line: String): Command {
        val tokens = tokenize(line.trim())
        if (tokens.isEmpty()) return Command.Unknown(line, "empty")
        return when (tokens[0]) {
            "list_item" -> parseListItem(tokens.drop(1), line)
            "search"    -> tokens.getOrNull(1)?.let { Command.Search(it) }
                              ?: Command.Unknown(line, "search requires <name>")
            "subscribe" -> parseSubscribe(tokens.drop(1), line)
            "buy"       -> parseBuy(tokens.drop(1), line)
            "stop"      -> Command.Stop
            "set"       -> if (tokens.size >= 3)
                              Command.Set(tokens[1], tokens.drop(2).joinToString(" "))
                           else Command.Unknown(line, "set expects <key> <value>")
            "get"       -> Command.Get(tokens.getOrNull(1))
            else        -> Command.Unknown(line, "unknown verb '${tokens[0]}'")
        }
    }

    private fun parseListItem(args: List<String>, line: String): Command =
        when (args.size) {
            // <name> <qty> — id auto-generated (convenience form)
            2 -> args[1].toIntOrNull()?.let { Command.ListItem(itemId = null, name = args[0], qty = it) }
                    ?: Command.Unknown(line, "qty must be int")
            // <item_id> <name> <qty> — caller-chosen id, so a pre-written input
            // file can reference it later in `buy <item_id>`.
            3 -> args[2].toIntOrNull()?.let { Command.ListItem(itemId = args[0], name = args[1], qty = it) }
                    ?: Command.Unknown(line, "qty must be int")
            else -> Command.Unknown(line, "list_item expects [item_id] <name> <qty>")
        }

    private fun parseSubscribe(args: List<String>, line: String): Command {
        if (args.size != 1) return Command.Unknown(line, "subscribe expects <host>:<port>")
        val parts = args[0].split(":")
        if (parts.size != 2) return Command.Unknown(line, "expected host:port")
        val port = parts[1].toIntOrNull() ?: return Command.Unknown(line, "port must be int")
        return Command.Subscribe(parts[0], port)
    }

    private fun parseBuy(args: List<String>, line: String): Command {
        if (args.size != 2) return Command.Unknown(line, "buy expects <item_id> <qty>")
        val qty = args[1].toIntOrNull() ?: return Command.Unknown(line, "qty must be int")
        return Command.Buy(args[0], qty)
    }

    internal fun tokenize(s: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c == '"' -> {
                    val end = s.indexOf('"', i + 1)
                    if (end < 0) { out += s.substring(i + 1); return out }
                    out += s.substring(i + 1, end); i = end + 1
                }
                else -> {
                    var j = i
                    while (j < s.length && !s[j].isWhitespace()) j++
                    out += s.substring(i, j); i = j
                }
            }
        }
        return out
    }
}
