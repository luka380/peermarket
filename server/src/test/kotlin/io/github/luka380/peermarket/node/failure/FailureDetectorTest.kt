package io.github.luka380.peermarket.node.failure

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FailureDetectorTest {
    private val peer = Peer(NodeId("x"), "h", 1)

    private class Setup(test: TestScope, peer: Peer) {
        var witness: Boolean? = false
        var paused = 0L
        val lines = ArrayList<Pair<Long, String>>()
        val dead = ArrayList<Peer>()
        val questions = ArrayList<Long>()
        private val runtime = NodeRuntime(test.backgroundScope, Random(1), { test.currentTime + paused }, { throw it })
        val detector =
            FailureDetector(
                runtime,
                Settings(weakFailMs = 4_000, strongFailMs = 10_000),
                EventLog().also { it.listen { line -> lines += test.currentTime to line } },
                watched = { listOf(peer) },
                ping = {},
                askWitness = {
                    questions += test.currentTime
                    witness
                },
                onDead = dead::add,
            )

        suspend fun pass(milliseconds: Long, answering: Peer? = null) {
            repeat((milliseconds / 200).toInt()) {
                answering?.let { detector.heard(it.id) }
                detector.check()
                delay(200)
            }
        }
    }

    private fun check(body: suspend Setup.() -> Unit) = runTest { Setup(this, peer).body() }

    @Test
    fun `a dead node passes both limits, with a confirmation in between`() =
        check {
            pass(20_000)
            assertEquals(listOf("[SYS-WEAK-FAIL] node:x", "[SYS-STRONG-FAIL] node:x"), lines.map { it.second })
            assertTrue(lines[0].first in 4_000..4_400)
            assertTrue(lines[1].first in 10_000..10_400)
            assertTrue(questions.first() in lines[0].first..lines[1].first)
            assertEquals(listOf(peer), dead)
            assertTrue(detector.isDead(peer.id))
        }

    @Test
    fun `nobody is given up without a witness, or against one`() {
        for (answer in listOf(null, true)) {
            check {
                witness = answer
                pass(60_000)
                assertEquals(listOf("[SYS-WEAK-FAIL] node:x"), lines.map { it.second })
                assertEquals(emptyList(), dead)
                witness = false
                pass(5_000)
                assertEquals(listOf(peer), dead)
            }
        }
    }

    @Test
    fun `a node that answers again starts from zero`() =
        check {
            pass(9_000)
            assertTrue(detector.isSuspected(peer.id))
            detector.heard(peer.id)
            assertEquals(false, detector.isSuspected(peer.id))
            pass(9_000)
            assertEquals(emptyList(), dead)
            pass(2_000)
            assertEquals(listOf(peer), dead)
            detector.heard(peer.id)
            assertEquals(false, detector.isDead(peer.id))
        }

    @Test
    fun `a node that was asleep itself does not blame the others`() =
        check {
            pass(2_000, answering = peer)
            paused += 60_000
            pass(3_000)
            assertEquals(emptyList(), lines)
        }
}
