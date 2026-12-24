package io.github.luka380.peermarket.node.cli

import io.github.luka380.peermarket.node.config.Address
import io.github.luka380.peermarket.shared.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CommandTest {
    @Test
    fun `every command is understood`() {
        val bike = ItemId("bike")
        val address = Address("10.0.0.1", 7001)
        val expected =
            mapOf(
                """list_item bike "Red Bike" 5""" to Command.ListItem(bike, "Red Bike", 5),
                "  list_item   bike  Bike  5 " to Command.ListItem(bike, "Bike", 5),
                "search red bike" to Command.Search("red bike"),
                """search "red bike"""" to Command.Search("red bike"),
                "buy bike 2" to Command.Buy(bike, 2),
                "subscribe 10.0.0.1:7001" to Command.Subscribe(address),
                "unsubscribe 10.0.0.1:7001" to Command.Unsubscribe(address),
                "get" to Command.Get(null),
                "get latency.minMs" to Command.Get("latency.minMs"),
                "set latency.minMs 5" to Command.Set("latency.minMs", "5"),
                "status" to Command.Status,
                "help" to Command.Help,
                "stop" to Command.Stop,
            )
        for ((line, command) in expected) assertEquals(command, Command.parse(line), line)
    }

    @Test
    fun `mistakes are explained`() {
        val mistakes =
            listOf(
                "buy bike",
                "buy bike 1 2",
                "buy bike 0",
                "buy bike -5",
                "buy bike 1.5",
                "buy bike 99999999999",
                "buy b!ke 1",
                "list_item bike Red Bike 5",
                """list_item bike "Red Bike 5""",
                """list_item bike "" 5""",
                "search",
                "subscribe somewhere",
                "subscribe 10.0.0.1:0",
                "set latency.minMs",
                "sell bike",
            )
        for (line in mistakes) {
            val error = assertFailsWith<CommandError>(line) { Command.parse(line) }
            assertEquals(false, error.message.isNullOrBlank())
        }
    }
}
