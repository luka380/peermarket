package io.github.luka380.peermarket.ui.discovery

/**
 * Endpoint translator. The harness sidecar lives on the docker bridge and
 * exposes one port on the host (default 127.0.0.1:7700). Every cluster URL
 * goes through it as:
 *
 *   ws://<harness>/tunnel/<docker-internal-host>/<docker-internal-port>/<path>
 *
 * Letting the GUI behave as if it were a container on the bridge while only
 * holding one socket to the outside world.
 */
data class HarnessClient(
    val host: String = System.getenv("HARNESS_HOST") ?: "127.0.0.1",
    val port: Int = System.getenv("HARNESS_PORT")?.toIntOrNull() ?: 7700,
) {
    /** REST endpoint that returns the JSON peer list. */
    fun peersUrl(): String = "http://$host:$port/peers"

    /** Tunnel URL for a /control WebSocket to a node at [innerHost]:[innerPort]. */
    fun controlWsUrl(innerHost: String, innerPort: Int): String =
        "ws://$host:$port/tunnel/$innerHost/$innerPort/control"

    /** Host:port the WS client should connect to (always the harness's). */
    val gatewayHost: String get() = host
    val gatewayPort: Int  get() = port

    /** Path component of a tunneled control URL — what to pass to ktor's webSocketSession `path`. */
    fun controlPath(innerHost: String, innerPort: Int): String =
        "/tunnel/$innerHost/$innerPort/control"
}
