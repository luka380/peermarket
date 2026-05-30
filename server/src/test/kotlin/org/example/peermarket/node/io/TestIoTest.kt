package org.example.peermarket.node.io

import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TestIoTest {

    private val base = Paths.get("files")

    @Test
    fun `cli arg name wins`() {
        val s = TestIo.resolve(arrayOf("test-1"), emptyMap(), base)
        assertEquals("test-1", s.name)
        assertEquals(base.resolve("test-1-input"), s.input)
        assertEquals(base.resolve("test-1-output"), s.output)
    }

    @Test
    fun `env name used when no arg`() {
        val s = TestIo.resolve(emptyArray(), mapOf("TEST_NAME" to "run9"), base)
        assertEquals("run9", s.name)
        assertEquals(base.resolve("run9-input"), s.input)
        assertEquals(base.resolve("run9-output"), s.output)
    }

    @Test
    fun `defaults when nothing specified`() {
        val s = TestIo.resolve(emptyArray(), emptyMap(), base)
        assertNull(s.name)
        assertEquals(base.resolve("input.txt"), s.input)
        assertEquals(base.resolve("output.txt"), s.output)
    }

    @Test
    fun `env path arg is ignored as a name`() {
        // A `.env` config-file arg must not be treated as the test name.
        val s = TestIo.resolve(arrayOf("node.env"), emptyMap(), base)
        assertNull(s.name)
        assertEquals(base.resolve("input.txt"), s.input)
    }

    @Test
    fun `cli arg beats env`() {
        val s = TestIo.resolve(arrayOf("argname"), mapOf("TEST_NAME" to "envname"), base)
        assertEquals("argname", s.name)
    }
}
