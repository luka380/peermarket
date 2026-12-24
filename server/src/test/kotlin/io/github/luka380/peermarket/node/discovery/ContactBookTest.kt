package io.github.luka380.peermarket.node.discovery

import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ContactBookTest {
    private val a = Contact("10.0.0.1", 1)
    private val b = Contact("10.0.0.2", 2)
    private val newcomer = Contact("10.0.0.9", 9)
    private var time = 1_000_000L
    private var saved = SavedContacts()

    /** What is found at an address. A member of the network "net" unless something else is said here. */
    private val sights = HashMap<Contact, Sight>()
    private var book = open()

    private fun open() =
        ContactBook(saved, { time }, Random(1), { saved = it }) { sights[it] ?: Sight.Member("net") }

    private fun ask(request: BootstrapRequest): BootstrapReply = runBlocking { book.answer(request) }

    private fun register(contact: Contact, network: String = "net") = ask(Register(contact, network))

    private fun join(vararg failed: Contact, by: Contact = newcomer) = ask(Join(by, failed.toList()))

    @Test
    fun `only one of the first nodes starts the network`() {
        assertEquals(StartNetwork, join())
        assertEquals(Wait, join(by = b))
        time += 11_000
        assertEquals(StartNetwork, join(by = b), "the first one has never come back")
        register(b)
        assertEquals(Referral(b), join())
    }

    @Test
    fun `newcomers get one contact, and not always the same`() {
        register(a)
        register(b)
        assertEquals(setOf(a, b), List(100) { assertIs<Referral>(join()).contact }.toSet())
    }

    @Test
    fun `a contact is only forgotten if there is certainly no member`() {
        register(a)
        assertEquals(Referral(a), join(a), "the newcomer may be mistaken")
        sights[a] = Sight.Unclear
        assertEquals(Unreachable(1), join(a))
        assertEquals(Referral(a), join(), "it may be back")
        sights[a] = Sight.Nobody
        assertEquals(StartNetwork, join(a))
    }

    @Test
    fun `when all nodes have ended and start again at their old addresses, there is a new network`() {
        register(a)
        register(b)
        // Both processes are there again, but not in a network.
        sights[a] = Sight.Nobody
        sights[b] = Sight.Nobody
        assertEquals(Referral(b), join(by = a), "it is not sent to itself")
        assertEquals(StartNetwork, join(b, by = a))
        assertEquals(Wait, join(by = b))
        assertEquals(Registered, register(a, "new"))
        assertEquals(Referral(a), join(by = b))
    }

    @Test
    fun `a server that was cut off from everybody lets nobody start a second network`() {
        register(a)
        register(b)
        sights[a] = Sight.Unclear
        sights[b] = Sight.Unclear
        repeat(75) {
            time += 1_000
            assertEquals(Unreachable(2), join(a, b))
        }
        sights.clear()
        assertIs<Referral>(join(a, b))
        assertEquals(setOf(a, b), book.known)
    }

    @Test
    fun `it does not wait forever for machines that are gone`() {
        register(a)
        sights[a] = Sight.Unclear
        time += 9 * 60_000
        assertEquals(Unreachable(1), join(a))
        time += 2 * 60_000
        assertEquals(StartNetwork, join(a))
        assertEquals(Wait, join(a, by = b))
    }

    @Test
    fun `contacts that the network no longer names are forgotten`() {
        register(a)
        repeat(12) {
            time += 60_000
            register(b)
        }
        assertEquals(setOf(b), book.known)
        ask(Unregister(b))
        assertEquals(StartNetwork, join())
    }

    @Test
    fun `the members of two networks are not mixed`() {
        register(a)
        assertEquals(OtherNetwork, register(b, "other"))
        assertEquals(setOf(a), book.known)
        sights[a] = Sight.Member("other")
        assertEquals(Registered, register(b, "other"), "the first network has ended")
        assertEquals(setOf(b), book.known)
    }

    @Test
    fun `after a restart it still knows the network, and since when nobody was heard`() {
        register(a)
        sights[a] = Sight.Unclear
        time += 5 * 60_000
        book = open()
        assertEquals(setOf(a), book.known)
        assertEquals(Unreachable(1), join(a))
        time += 6 * 60_000
        book = open()
        assertEquals(StartNetwork, join(a))
        book = open()
        assertEquals(emptySet(), book.known)
    }
}
