package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.node.shard.ShardDirectory
import io.github.luka380.peermarket.node.topology.Answer
import io.github.luka380.peermarket.node.topology.Overlay
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.protocol.Search
import io.github.luka380.peermarket.shared.protocol.SearchReply
import io.github.luka380.peermarket.shared.protocol.StoredListing
import kotlinx.coroutines.delay

/**
 * Finds listings by a part of their name. A name does not tell in which shard a listing is, so every shard is asked.
 * It counts as searched when a majority of its group has answered: then no confirmed listing or purchase was missed.
 */
class SearchEngine(
    private val runtime: NodeRuntime,
    private val overlay: Overlay,
    private val directory: ShardDirectory,
    private val log: EventLog,
) {
    class Result(val listings: List<Listing>, val missingShards: Set<Int>, val truncated: Boolean)

    suspend fun search(text: String) {
        val result = find(text)
        result.listings.forEach(log::searchResult)
        if (result.truncated) log.node("there are more results than can be shown")
        log.searchDone(text, result.listings.size, result.missingShards.size)
    }

    suspend fun find(text: String): Result {
        val deadline = runtime.now() + LIMIT_MS
        val replies = HashMap<NodeId, SearchReply>()
        var missing = (0 until Shards.COUNT).toSet()
        while (true) {
            val targets = missing.flatMap { directory[it]?.members.orEmpty() }.map { it.id }.distinct()
            val answers = overlay.askAll(targets, Search(text), ROUND_LIMIT_MS) { missing(it.replies()).isEmpty() }
            replies += answers.replies()
            missing = missing(replies)
            if (missing.isEmpty() || runtime.now() > deadline) break
            // Some shard is just moving to other nodes. The news about its new group arrives shortly.
            delay(PAUSE_MS)
        }
        val newest = HashMap<ItemId, StoredListing>()
        for (match in replies.values.flatMap { it.matches }) {
            newest.merge(match.listing.id, match) { a, b -> maxOf(a, b, compareBy { it.ballot }) }
        }
        return Result(
            newest.values.map { it.listing }.sortedBy { it.id },
            missing,
            replies.values.any { it.truncated },
        )
    }

    private fun List<Answer>.replies(): Map<NodeId, SearchReply> =
        mapNotNull { answer -> (answer.message as? SearchReply)?.let { answer.from to it } }.toMap()

    private fun missing(replies: Map<NodeId, SearchReply>): Set<Int> =
        (0 until Shards.COUNT).filterTo(HashSet()) { shard ->
            val group = directory[shard]
            group == null || group.members.count { replies[it.id]?.epochs?.get(shard) == group.epoch } < group.majority
        }

    private companion object {
        const val LIMIT_MS = 8_000L
        const val ROUND_LIMIT_MS = 3_000L
        const val PAUSE_MS = 500L
    }
}
