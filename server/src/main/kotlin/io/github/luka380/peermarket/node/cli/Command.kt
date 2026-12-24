package io.github.luka380.peermarket.node.cli

import io.github.luka380.peermarket.node.config.Address
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Limits

class CommandError(message: String) : Exception(message)

sealed interface Command {
    /** Whether the other nodes have to help. The rest works even before the node has found them. */
    val needsNetwork: Boolean get() = this is ListItem || this is Search || this is Subscribe || this is Buy

    data class ListItem(val item: ItemId, val name: String, val quantity: Int) : Command

    data class Search(val text: String) : Command

    data class Subscribe(val address: Address) : Command

    data class Unsubscribe(val address: Address) : Command

    data class Buy(val item: ItemId, val quantity: Int) : Command

    /** Shows one setting, or all of them. */
    data class Get(val key: String?) : Command

    data class Set(val key: String, val value: String) : Command

    data object Status : Command

    data object Help : Command

    data object Stop : Command

    companion object {
        val HELP =
            """
            list_item <item_id> <name> <quantity>  offer something; put names with spaces in "quotes"
            search <part of a name>                find listings in the whole network
            buy <item_id> <quantity>               buy something
            subscribe <host:port>                  hear about new listings of a node
            unsubscribe <host:port>                stop hearing about them
            status                                 this node, its neighbours, and what it stores
            get [setting] / set <setting> <value>  show or change settings of this node
            stop                                   hand everything over and leave the network
            """.trimIndent()

        fun parse(line: String): Command {
            val words = split(line)
            val arguments = words.drop(1)

            fun expect(count: Int, usage: String) {
                if (arguments.size != count) throw CommandError("usage: $usage")
            }
            return when (words.firstOrNull()) {
                "list_item" -> {
                    expect(3, "list_item <item_id> <name> <quantity>")
                    ListItem(item(arguments[0]), name(arguments[1]), quantity(arguments[2]))
                }

                // Names are often typed without quotes here, and there is nothing else the words could mean.
                "search" -> Search(name(arguments.joinToString(" ")))

                "subscribe" -> {
                    expect(1, "subscribe <host:port>")
                    Subscribe(address(arguments[0]))
                }

                "unsubscribe" -> {
                    expect(1, "unsubscribe <host:port>")
                    Unsubscribe(address(arguments[0]))
                }

                "buy" -> {
                    expect(2, "buy <item_id> <quantity>")
                    Buy(item(arguments[0]), quantity(arguments[1]))
                }

                "get" -> Get(arguments.firstOrNull())

                "set" -> {
                    expect(2, "set <setting> <value>")
                    Set(arguments[0], arguments[1])
                }

                "status" -> Status
                "help" -> Help
                "stop" -> Stop
                else -> throw CommandError("unknown command \"${words.firstOrNull().orEmpty()}\", try help")
            }
        }

        private fun item(text: String): ItemId {
            if (!Limits.isIdentifier(text)) {
                throw CommandError("an item id has at most 64 letters, digits, dots, dashes and underscores")
            }
            return ItemId(text)
        }

        private fun name(text: String): String {
            if (!Limits.isName(text)) {
                throw CommandError("a name has 1 to ${Limits.MAX_NAME_LENGTH} characters and no quotes in it")
            }
            return text
        }

        private fun quantity(text: String): Int =
            text.toIntOrNull()?.takeIf(Limits::isQuantity)
                ?: throw CommandError("a quantity is a number from 1 to ${Limits.MAX_QUANTITY}")

        private fun address(text: String): Address =
            Address.parse(text) ?: throw CommandError("an address looks like 192.168.1.20:7001")

        /** Splits at spaces, except inside quotes. */
        internal fun split(line: String): List<String> {
            val words = ArrayList<String>()
            val word = StringBuilder()
            var quoted = false
            var started = false
            for (char in line) {
                when {
                    char == '"' -> {
                        quoted = !quoted
                        started = true
                    }

                    char.isWhitespace() && !quoted -> {
                        if (started) words += word.toString()
                        word.clear()
                        started = false
                    }

                    else -> {
                        word.append(char)
                        started = true
                    }
                }
            }
            if (quoted) throw CommandError("a quote is missing")
            if (started) words += word.toString()
            return words
        }
    }
}
