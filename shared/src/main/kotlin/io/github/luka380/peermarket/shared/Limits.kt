package io.github.luka380.peermarket.shared

/** What is accepted from people and from other nodes. */
object Limits {
    const val MAX_NAME_LENGTH = 100
    const val MAX_QUANTITY = 1_000_000_000
    const val MAX_ITEMS_PER_SHARD = 2_000
    const val MAX_SEARCH_RESULTS = 500

    /** Large enough for the complete state of a full shard. */
    const val MAX_PEER_FRAME_BYTES = 8L * 1024 * 1024
    const val MAX_CONTROL_FRAME_BYTES = 64L * 1024

    private val identifier = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

    fun isIdentifier(text: String): Boolean = identifier.matches(text)

    /** Names are printed inside quotes on one line, so neither quotes nor line breaks may occur in them. */
    fun isName(text: String): Boolean =
        text.isNotBlank() && text.length <= MAX_NAME_LENGTH && text.none { it == '"' || it.isISOControl() }

    fun isQuantity(quantity: Int): Boolean = quantity in 1..MAX_QUANTITY
}
