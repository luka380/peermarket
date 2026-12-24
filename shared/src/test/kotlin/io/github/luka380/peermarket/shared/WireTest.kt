package io.github.luka380.peermarket.shared

import io.github.luka380.peermarket.shared.protocol.Accept
import io.github.luka380.peermarket.shared.protocol.ControlWire
import io.github.luka380.peermarket.shared.protocol.Envelope
import io.github.luka380.peermarket.shared.protocol.Exchange
import io.github.luka380.peermarket.shared.protocol.Find
import io.github.luka380.peermarket.shared.protocol.GroupAccept
import io.github.luka380.peermarket.shared.protocol.LockRequest
import io.github.luka380.peermarket.shared.protocol.MalformedMessage
import io.github.luka380.peermarket.shared.protocol.Message
import io.github.luka380.peermarket.shared.protocol.Ok
import io.github.luka380.peermarket.shared.protocol.Prepare
import io.github.luka380.peermarket.shared.protocol.RunCommand
import io.github.luka380.peermarket.shared.protocol.Seal
import io.github.luka380.peermarket.shared.protocol.Search
import io.github.luka380.peermarket.shared.protocol.StoredListing
import io.github.luka380.peermarket.shared.protocol.Wire
import io.github.luka380.peermarket.shared.protocol.isSensible
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WireTest {
    private val peer = Peer(NodeId("n1"), "10.0.0.1", 7001)
    private val bike = ItemId("bike")
    private val shard = Shards.of(bike)
    private val listing =
        Listing(bike, "Red Bike", 5, 2, peer, "origin", mapOf(NodeId("n2") to Purchase(7, 2, 5)), forgottenUpTo = 3)
    private val stored = StoredListing(Ballot(1, 2, peer.id), listing)

    private fun envelope(message: Message) = Envelope(
        1,
        peer.id,
        NodeId("n2"),
        ULong.MAX_VALUE,
        9,
        message,
        replyTo = 4,
    )

    @Test
    fun `messages arrive as they were sent`() {
        for (message in listOf(Ok, Find(3u), Accept(shard, stored), LockRequest(bike, Ticket(3, peer.id)))) {
            assertEquals(envelope(message), Wire.decodeEnvelope(Wire.encode(envelope(message))))
        }
    }

    @Test
    fun `whatever is not a message is reported as malformed`() {
        val good = Wire.encode(envelope(Ok))
        val bad =
            listOf(
                "",
                "hello",
                "[]",
                "{}",
                "null",
                good.dropLast(1),
                good.replace("\"OK\"", "\"DROP_TABLES\""),
                good.replace("\"lamport\":9", "\"lamport\":\"x\""),
                good.replace("\"id\":1", "\"id\":99999999999999999999"),
                good.replace("\"lamport\"", "\"extra\":1,\"lamport\""),
                "[".repeat(5_000),
            )
        for (text in bad) assertFailsWith<MalformedMessage>(text.take(60)) { Wire.decodeEnvelope(text) }
        assertFailsWith<MalformedMessage> { Wire.decodeGreeting(good) }
        assertFailsWith<MalformedMessage> { ControlWire.decodeRequest("""{"type":"FORMAT_DISK","id":1}""") }
        assertEquals(RunCommand(1, "status"), ControlWire.decodeRequest("""{"type":"RUN","id":1,"line":"status"}"""))
    }

    @Test
    fun `well-formed nonsense is refused too`() {
        fun accept(change: Listing.() -> Listing, ofShard: Int = shard) =
            Accept(ofShard, stored.copy(listing = listing.change()))
        assertTrue(accept({ this }).isSensible())
        val group = ShardGroup(3, 2, listOf(peer))
        assertTrue(GroupAccept(Ballot(1, 1, peer.id), group).isSensible())
        val nonsense =
            listOf(
                accept({ copy(remaining = -1) }),
                accept({ copy(sold = -1) }),
                accept({ copy(name = "a\nb") }),
                accept({ copy(id = ItemId("a b")) }),
                accept({ copy(owner = peer.copy(port = 0)) }),
                accept({ copy(owner = peer.copy(host = "evil/path")) }),
                accept({ this }, ofShard = (shard + 1) % Shards.COUNT),
                Prepare(-1, bike, Ballot.ZERO),
                Prepare(Shards.COUNT, bike, Ballot.ZERO),
                Exchange(listOf(peer), epochs = emptyList()),
                Search("x".repeat(101)),
                GroupAccept(Ballot(1, 1, peer.id), group.copy(members = emptyList())),
                GroupAccept(Ballot(1, 1, peer.id), group.copy(members = listOf(peer, peer))),
                Seal(epoch = 5, next = group),
            )
        for (message in nonsense) assertFalse(message.isSensible(), "$message")
    }
}
