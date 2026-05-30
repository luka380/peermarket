package org.example.peermarket.node.io

import org.example.peermarket.node.log.MarketLogger
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Per-node file-based command I/O. By default a node reads its commands from a
 * file under `./files` and mirrors every emitted tag into a matching output file
 * (in addition to the existing sink, so stdout + the GUI /control stream keep
 * working — see [org.example.peermarket.node.control.ControlSink]).
 *
 * Name precedence: first non-`.env` CLI arg, then the `TEST_NAME` env var, else none.
 *
 *   name "test-1" -> files/test-1-input , files/test-1-output
 *   no name       -> files/input.txt    , files/output.txt
 *
 * The input file is created empty if absent ("makes or uses"). The output file is
 * truncated on start and flushed per line so it can be followed live.
 */
object TestIo {

    data class Spec(val name: String?, val input: Path, val output: Path)

    fun resolveName(args: Array<String>, env: Map<String, String> = System.getenv()): String? =
        args.firstOrNull { !it.endsWith(".env") }?.takeIf { it.isNotBlank() }
            ?: env["TEST_NAME"]?.takeIf { it.isNotBlank() }

    fun resolve(
        args: Array<String>,
        env: Map<String, String> = System.getenv(),
        baseDir: Path = Paths.get("files"),
    ): Spec {
        val name = resolveName(args, env)
        return if (name != null)
            Spec(name, baseDir.resolve("$name-input"), baseDir.resolve("$name-output"))
        else
            Spec(null, baseDir.resolve("input.txt"), baseDir.resolve("output.txt"))
    }

    /**
     * Ensures the base dir + input file exist, truncates+opens the output file, and
     * tees every [MarketLogger] line into it. Returns the input path for the CLI
     * loop to replay at startup.
     */
    fun install(spec: Spec): Path {
        spec.input.parent?.let { Files.createDirectories(it) }
        if (!Files.exists(spec.input)) Files.createFile(spec.input)
        val writer = Files.newBufferedWriter(spec.output)
        val previous = MarketLogger.sink
        MarketLogger.sink = { line ->
            previous(line)
            synchronized(writer) {
                runCatching { writer.write(line); writer.newLine(); writer.flush() }
            }
        }
        Runtime.getRuntime().addShutdownHook(Thread {
            runCatching { synchronized(writer) { writer.flush(); writer.close() } }
        })
        return spec.input
    }
}
