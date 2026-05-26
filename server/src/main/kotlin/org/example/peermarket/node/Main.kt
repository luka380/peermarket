package org.example.peermarket.node

import org.example.peermarket.node.log.MarketLogger

/**
 * CLI entry for a single PeerMarket node.
 *
 * Subsystems are stubs for now — they are wired up in the implementation
 * plan that follows this spec.
 */
fun main(args: Array<String>) {
    val configPath = args.firstOrNull() ?: "node.conf"
    MarketLogger.boot("starting node with config=$configPath")
    // Lifecycle stub. Real boot order:
    //   1. Load config
    //   2. Resolve node_id (UUIDv7)
    //   3. Start LatencyShaper
    //   4. Start Ktor server (/ws, /control)
    //   5. Discovery (mDNS → fallback bootstrap)
    //   6. Join overlay (Chord finger table, shard membership)
    //   7. Start heartbeats, gossip, mutex managers
    //   8. CLI loop on stdin: list_item / search / subscribe / buy / stop
    println("PeerMarket node scaffold up — implementation pending.")
}
