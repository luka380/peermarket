package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.Ballot
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.Ticket
import io.github.luka380.peermarket.shared.protocol.Accept
import io.github.luka380.peermarket.shared.protocol.GroupAccept
import io.github.luka380.peermarket.shared.protocol.GroupPrepare
import io.github.luka380.peermarket.shared.protocol.GroupPromise
import io.github.luka380.peermarket.shared.protocol.LockAnnounce
import io.github.luka380.peermarket.shared.protocol.LockLeave
import io.github.luka380.peermarket.shared.protocol.LockWaiting
import io.github.luka380.peermarket.shared.protocol.Ok
import io.github.luka380.peermarket.shared.protocol.Prepare
import io.github.luka380.peermarket.shared.protocol.Promise
import io.github.luka380.peermarket.shared.protocol.Refusal
import io.github.luka380.peermarket.shared.protocol.Refused
import io.github.luka380.peermarket.shared.protocol.ShardState
import io.github.luka380.peermarket.shared.protocol.StoredListing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ReplicaTest {
    private val a = NodeId("a")
    private val b = NodeId("b")
    private val peer = Peer(a, "h", 1)
    private val bike = ItemId("bike")
    private val shard = Shards.of(bike)
    private var time = 0L
    private val replica = Replica(ShardState(ShardGroup(shard, 3, listOf(peer)), emptyList()), { time })

    private fun value(round: Long, remaining: Int, epoch: Long = 3) =
        StoredListing(Ballot(epoch, round, a), Listing(bike, "Bike", remaining, 0, peer, "o"))

    private fun prepare(round: Long, epoch: Long = 3) = replica.prepare(Prepare(shard, bike, Ballot(epoch, round, a)))

    private fun refusal(answer: Any): Refusal = assertIs<Refused>(answer).reason

    @Test
    fun `a promise keeps older attempts out, also when they arrive late or twice`() {
        assertNull(assertIs<Promise>(prepare(1)).accepted)
        assertEquals(Ok, replica.accept(Accept(shard, value(1, remaining = 5))))
        assertEquals(value(1, 5), assertIs<Promise>(prepare(4)).accepted)
        assertEquals(Refusal.OLDER_BALLOT, refusal(replica.accept(Accept(shard, value(2, remaining = 99)))))
        assertEquals(Refusal.OLDER_BALLOT, refusal(prepare(3)))
        assertEquals(Ok, replica.accept(Accept(shard, value(4, remaining = 4))))
        assertEquals(Ok, replica.accept(Accept(shard, value(4, remaining = 4))), "repeated")
        replica.repair(value(1, remaining = 5))
        assertEquals(4, replica.stored(bike)?.listing?.remaining, "an old copy does not come back")
    }

    @Test
    fun `a late copy that a promise keeps out is reported, so that it can be written again`() {
        prepare(1)
        replica.accept(Accept(shard, value(1, remaining = 5)))
        assertEquals(true, replica.repair(value(1, remaining = 5)), "nothing new")
        prepare(7)
        assertEquals(false, replica.repair(value(3, remaining = 4)))
        assertEquals(5, replica.stored(bike)?.listing?.remaining)
        assertEquals(true, replica.repair(value(8, remaining = 3)))
    }

    @Test
    fun `other groups and sealed groups change nothing`() {
        prepare(1)
        assertEquals(Refusal.OTHER_GROUP, refusal(replica.accept(Accept(shard, value(9, 1, epoch = 2)))))
        assertEquals(Refusal.OTHER_GROUP, refusal(prepare(9, epoch = 4)))
        replica.accept(Accept(shard, value(1, remaining = 5)))
        assertEquals(listOf(value(1, 5)), replica.seal().listings)
        assertEquals(Refusal.OTHER_GROUP, refusal(replica.accept(Accept(shard, value(9, remaining = 1)))))
        replica.repair(value(9, remaining = 1))
        assertEquals(5, replica.stored(bike)?.listing?.remaining)
    }

    @Test
    fun `an agreed next group is found by whoever asks next`() {
        val next = ShardGroup(shard, 4, listOf(peer))
        assertNull(assertIs<GroupPromise>(replica.prepareGroup(GroupPrepare(shard, Ballot(3, 1, a)))).group)
        assertEquals(Ok, replica.acceptGroup(GroupAccept(Ballot(3, 1, a), next)))
        assertEquals(next, assertIs<GroupPromise>(replica.prepareGroup(GroupPrepare(shard, Ballot(3, 2, b)))).group)
        assertEquals(Refusal.OLDER_BALLOT, refusal(replica.acceptGroup(GroupAccept(Ballot(3, 1, a), next))))
        assertEquals(0, replica.undecidedSince)
    }

    @Test
    fun `waiting buyers are named to each other until they leave or fall silent`() {
        fun announce(buyer: NodeId, number: Long) =
            assertIs<LockWaiting>(
                replica.announce(LockAnnounce(shard, 3, bike, Ticket(number, buyer)), leaseMs = 1_000),
            ).tickets
        assertEquals(emptyList(), announce(a, 1))
        assertEquals(listOf(Ticket(1, a)), announce(b, 2))
        replica.leave(LockLeave(shard, bike, Ticket(0, a)))
        assertEquals(listOf(Ticket(1, a)), announce(b, 2), "a late farewell from an earlier turn")
        replica.leave(LockLeave(shard, bike, Ticket(1, a)))
        assertEquals(emptyList(), announce(b, 2))
        time += 2_000
        assertEquals(emptyList(), announce(a, 3), "the other one has not been heard of for too long")
    }

    @Test
    fun `when the shard moves, a buyer that has died does not get more time`() {
        replica.announce(LockAnnounce(shard, 3, bike, Ticket(1, a)), leaseMs = 1_000)
        time += 900
        val next = Replica(replica.seal().copy(group = ShardGroup(shard, 4, listOf(peer))), { time })

        fun waiting() =
            assertIs<LockWaiting>(next.announce(LockAnnounce(shard, 4, bike, Ticket(2, b)), leaseMs = 1_000)).tickets
        assertEquals(listOf(Ticket(1, a)), waiting())
        time += 200
        assertEquals(emptyList(), waiting())
    }
}
