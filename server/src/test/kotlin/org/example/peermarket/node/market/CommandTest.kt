package org.example.peermarket.node.market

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
        assertEquals(Command.ListItem("Telefon", 3), CommandParser.parse("list_item Telefon 3"))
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
}
