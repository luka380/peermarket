package io.github.luka380.peermarket.node.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EnvFileTest {

    @Test fun `parses simple key value pairs`() {
        val m = EnvFile.parse(
            """
            LISTEN_PORT=7001
            BOOTSTRAP_HOST=127.0.0.1
            BOOTSTRAP_PORT=7000
            """.trimIndent()
        )
        assertEquals("7001",       m["LISTEN_PORT"])
        assertEquals("127.0.0.1",  m["BOOTSTRAP_HOST"])
        assertEquals("7000",       m["BOOTSTRAP_PORT"])
    }

    @Test fun `ignores blank lines and comments`() {
        val m = EnvFile.parse(
            """
            # a comment
            LISTEN_PORT=7001

                # indented comment
            BOOTSTRAP_HOST=h
            """.trimIndent()
        )
        assertEquals(2, m.size)
        assertEquals("7001", m["LISTEN_PORT"])
        assertEquals("h",    m["BOOTSTRAP_HOST"])
    }

    @Test fun `strips matching quotes`() {
        val m = EnvFile.parse(
            """
            A="hello world"
            B='also ok'
            C=raw
            """.trimIndent()
        )
        assertEquals("hello world", m["A"])
        assertEquals("also ok",     m["B"])
        assertEquals("raw",         m["C"])
    }

    @Test fun `keeps equals signs inside the value`() {
        val m = EnvFile.parse("CLUSTER_SECRET=abc=def=ghi")
        assertEquals("abc=def=ghi", m["CLUSTER_SECRET"])
    }

    @Test fun `rejects lines without equals`() {
        val ex = assertFailsWith<IllegalArgumentException> {
            EnvFile.parse("MALFORMED_LINE")
        }
        check("invalid .env line" in ex.message!!)
    }
}
