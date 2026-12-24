package io.github.luka380.peermarket.node.discovery

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlin.random.Random

/** What the bootstrap server finds when it looks for itself who is at an address. */
sealed interface Sight {
    data class Member(val network: String) : Sight

    /** Certainly nobody who is in a network: the port is closed, or a process was started there that has not joined. */
    data object Nobody : Sight

    /** No answer. The node may have died, or may only be cut off for a while. */
    data object Unclear : Sight
}

/** What has to survive a restart of the bootstrap server. */
@Serializable
data class SavedContacts(
    val network: String? = null,
    /** The last sign of life of any member, in milliseconds since 1970. */
    val heardAt: Long = 0,
    val contacts: List<Contact> = emptyList(),
)

/**
 * The knowledge of the bootstrap server: some members of one network, and nothing about how it is organised.
 *
 * There should never be two networks, because they could not be merged. So a newcomer may only start one if none
 * exists. Members that do not answer are no proof of that. The newcomer has to wait for them, until there has been no
 * sign of life for so long that they have most likely ended.
 *
 * It must only be used from one thread at a time.
 */
class ContactBook(
    saved: SavedContacts,
    /** The time of day, because it has to make sense after a restart too. */
    private val now: () -> Long,
    private val random: Random,
    private val save: (SavedContacts) -> Unit = {},
    private val look: suspend (Contact) -> Sight,
) {
    private var network = saved.network
    private var heardAt = saved.heardAt

    /** When each contact was last named by the network, in that order. */
    private val contacts = LinkedHashMap<Contact, Long>()
    private var starting: Long? = null

    init {
        saved.contacts.forEach { contacts[it] = heardAt }
    }

    val known: Set<Contact> get() = contacts.keys.toSet()

    suspend fun answer(request: BootstrapRequest): BootstrapReply =
        when (request) {
            is Register -> register(request)

            is Unregister -> {
                change { contacts -= request.contact }
                Registered
            }

            is Join -> refer(request.self, request.failed.take(MAX_FAILED).toSet())
        }

    private suspend fun register(request: Register): BootstrapReply {
        // The network it knows may have ended since the last time.
        if (request.network != network && contacts.isNotEmpty()) lookAt(contacts.keys.toList().takeLast(LOOK_AT_ONCE))
        if (request.network != network && contacts.isNotEmpty()) return OtherNetwork
        change {
            network = request.network
            starting = null
            heardAt = now()
            contacts -= request.contact
            contacts[request.contact] = heardAt
            // The network names living members all the time, so the ones it no longer names are not needed. This compares
            // with the latest news and not with the clock: if there are no news at all, everybody may only be cut off.
            contacts.values.removeIf { it < heardAt - KEEP_MS }
            if (contacts.size > MAX_CONTACTS) contacts -= contacts.keys.first()
        }
        return Registered
    }

    private suspend fun refer(newcomer: Contact, failed: Set<Contact>): BootstrapReply {
        // It would not ask if it were in a network, so whoever has registered this address before has ended.
        if (newcomer in contacts) change { contacts -= newcomer }

        // One node that cannot reach another may be mistaken, so the server looks for itself.
        val suspects = failed.filter { it in contacts }
        val sights =
            if (suspects.isEmpty()) {
                emptyMap()
            } else {
                lookAt((suspects + (contacts.keys - failed).shuffled(random)).take(LOOK_AT_ONCE))
            }
        val members = sights.filterValues { it is Sight.Member }.keys.intersect(contacts.keys)
        val untried = contacts.keys - sights.keys
        val contact =
            (members - failed).randomOrNull(random) ?: untried.randomOrNull(random) ?: members.randomOrNull(random)
        val started = starting
        return when {
            contact != null -> Referral(contact)
            contacts.isNotEmpty() && now() - heardAt < SILENCE_MS -> Unreachable(contacts.size)
            started != null && now() - started < START_LIMIT_MS -> Wait

            else -> {
                change { contacts.clear() }
                starting = now()
                StartNetwork
            }
        }
    }

    /** Looks for all [targets] at once, and forgets those that are certainly no members any more. */
    private suspend fun lookAt(targets: List<Contact>): Map<Contact, Sight> {
        val since = targets.associateWith { contacts[it] }
        val sights = coroutineScope { targets.map { async { it to look(it) } }.awaitAll() }.toMap()
        val gone =
            targets.filter {
                val sight = sights[it]
                val ended = sight == Sight.Nobody || (sight is Sight.Member && sight.network != network)
                // Somebody may have registered there while the server was looking.
                ended && contacts[it] == since[it]
            }
        val answered = sights.any { (contact, sight) -> sight is Sight.Member && contact !in gone }
        if (answered) heardAt = now()
        if (gone.isNotEmpty() || answered) change { contacts -= gone.toSet() }
        return sights
    }

    private fun change(action: () -> Unit) {
        action()
        save(SavedContacts(network, heardAt, contacts.keys.toList()))
    }

    private companion object {
        const val MAX_CONTACTS = 1_000
        const val MAX_FAILED = 20
        const val LOOK_AT_ONCE = 50
        const val START_LIMIT_MS = 10_000L
        const val KEEP_MS = 10 * 60 * 1_000L
        const val SILENCE_MS = 10 * 60 * 1_000L
    }
}
