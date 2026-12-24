package io.github.luka380.peermarket.node.io

import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TestIoTest {

    @Test
    fun `folder arg with default files`() {
        val s = TestIo.resolve(arrayOf("node1"), emptyMap())
        assertEquals("node1", s.folder)
        assertNull(s.test)
        assertEquals(Paths.get("node1").resolve("input.txt"), s.input)
        assertEquals(Paths.get("node1").resolve("output.txt"), s.output)
    }

    @Test
    fun `folder arg plus test arg`() {
        val s = TestIo.resolve(arrayOf("node1", "test-1"), emptyMap())
        assertEquals("node1", s.folder)
        assertEquals("test-1", s.test)
        assertEquals(Paths.get("node1").resolve("test-1-input"), s.input)
        assertEquals(Paths.get("node1").resolve("test-1-output"), s.output)
    }

    @Test
    fun `no args falls back to files folder`() {
        val s = TestIo.resolve(emptyArray(), emptyMap())
        assertNull(s.folder)
        assertNull(s.test)
        assertEquals(Paths.get("files").resolve("input.txt"), s.input)
        assertEquals(Paths.get("files").resolve("output.txt"), s.output)
    }

    @Test
    fun `test name from env when only folder arg given`() {
        val s = TestIo.resolve(arrayOf("node2"), mapOf("TEST_NAME" to "run9"))
        assertEquals("node2", s.folder)
        assertEquals("run9", s.test)
        assertEquals(Paths.get("node2").resolve("run9-input"), s.input)
    }

    @Test
    fun `env path arg is ignored as positional`() {
        // A `.env` config-file arg must not be taken as the folder or test.
        val s = TestIo.resolve(arrayOf("node1", "node.env"), emptyMap())
        assertEquals("node1", s.folder)
        assertNull(s.test)
        assertEquals(Paths.get("node1").resolve("input.txt"), s.input)
    }

    @Test
    fun `positional test arg beats env`() {
        val s = TestIo.resolve(arrayOf("node1", "argtest"), mapOf("TEST_NAME" to "envtest"))
        assertEquals("argtest", s.test)
    }
}
