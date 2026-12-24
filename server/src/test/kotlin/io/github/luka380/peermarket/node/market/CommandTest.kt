package io.github.luka380.peermarket.node.market

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CommandTest {

    @Test fun `tokenize splits on whitespace`() {
        assertEquals(listOf("list_item", "Telefon", "3"), CommandParser.tokenize("list_item Telefon 3"))
    }

    @Test fun `tokenize respects quoted runs`() {
        assertEquals(listOf("list_item", "Brz Telefon", "3"), CommandParser.tokenize("""list_item "Brz Telefon" 3"""))
    }

    @Test fun `parses list_item name+qty`() {
        assertEquals(Command.ListItem(null, "Telefon", 3), CommandParser.parse("list_item Telefon 3"))
    }

    @Test fun `parses list_item with explicit item_id`() {
        assertEquals(Command.ListItem("item-42", "Telefon", 3), CommandParser.parse("list_item item-42 Telefon 3"))
    }

    @Test fun `parses search`() {
        assertEquals(Command.Search("Phone"), CommandParser.parse("search Phone"))
    }

    @Test fun `parses subscribe`() {
        assertEquals(Command.Subscribe("127.0.0.1", 7001), CommandParser.parse("subscribe 127.0.0.1:7001"))
    }

    @Test fun `parses buy`() {
        assertEquals(Command.Buy("uuid", 2), CommandParser.parse("buy uuid 2"))
    }

    @Test fun `parses stop`() {
        assertEquals(Command.Stop, CommandParser.parse("stop"))
    }

    @Test fun `unknown verb yields Unknown`() {
        assertTrue(CommandParser.parse("foobar") is Command.Unknown)
    }

    @Test fun `bad qty yields Unknown`() {
        assertTrue(CommandParser.parse("list_item Telefon NaN") is Command.Unknown)
    }

    @Test
    fun parses_set_and_get() {
        assertEquals(Command.Set("failure.weakFailMs", "1234"), CommandParser.parse("set failure.weakFailMs 1234"))
        assertEquals(Command.Set("discovery.providers", "static, mdns"),
            CommandParser.parse("set discovery.providers static, mdns"))
        assertEquals(Command.Get("latency.linkHardMs"), CommandParser.parse("get latency.linkHardMs"))
        assertEquals(Command.Get(null), CommandParser.parse("get"))
        assertEquals("set expects <key> <value>", (CommandParser.parse("set onlykey") as Command.Unknown).reason)
    }
}
