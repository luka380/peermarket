package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.id.NodeId

/** User-originated requests handed to the [Store.dispatch]. */
sealed interface Intent {
    data class AttachTo(val host: String, val port: Int) : Intent
    data object Detach : Intent

    // Commands routed to the attached node — semantically identical to its CLI.
    data class FireListItem(val name: String, val qty: Int) : Intent
    data class FireSearch(val name: String) : Intent
    data class FireSubscribe(val host: String, val port: Int) : Intent
    data class FireBuy(val itemId: String, val qty: Int) : Intent

    // Observer-only controls — affect simulation, not market state.
    data class AdjustLatency(val peer: NodeId, val ms: Int) : Intent
    /** Set the simulated latency on one specific directed edge: source → target.
     *  Sent to the SOURCE node's /control directly, without touching the GUI's
     *  primary attachment. */
    data class SetEdgeLatency(
        val sourceHost: String, val sourceControlPort: Int,
        val targetPeerKey: String, val ms: Int,
    ) : Intent
    data class KillNode(val target: NodeId) : Intent

    // Settings plumbing — no UI panel yet; wired for future use.
    data object RequestSettings : Intent
    data class FireSetSetting(val key: String, val value: String) : Intent

    // Form field updates.
    data class SetField(val update: PendingForms.() -> PendingForms) : Intent
}
