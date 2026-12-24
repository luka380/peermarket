package io.github.luka380.peermarket.node.io

import io.github.luka380.peermarket.node.log.MarketLogger
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Per-node file-based command I/O. Each node reads its commands from a file inside
 * its own folder and mirrors every emitted tag into a matching output file (in
 * addition to the existing sink, so stdout + the GUI /control stream keep working —
 * see [io.github.luka380.peermarket.node.control.ControlSink]).
 *
 * CLI positional args (after the optional `.env` path are filtered out):
 *   args[0] = node folder, args[1] = test name; the test name also falls back to the
 *   `TEST_NAME` env var. With no folder arg, the shared `./files` folder is used.
 *
 *   server node1            -> node1/input.txt    , node1/output.txt
 *   server node1 test-1     -> node1/test-1-input , node1/test-1-output
 *   server                  -> files/input.txt    , files/output.txt   (fallback)
 *   TEST_NAME=test-1 server  -> files/test-1-input , files/test-1-output
 *
 * The input file is created empty if absent ("makes or uses"). The output file is
 * truncated on start and flushed per line so it can be followed live.
 */
object TestIo {

    data class Spec(val folder: String?, val test: String?, val input: Path, val output: Path)

    fun resolve(
        args: Array<String>,
        env: Map<String, String> = System.getenv(),
        defaultBase: Path = Paths.get("files"),
    ): Spec {
        val positional = args.filter { !it.endsWith(".env") }.filter { it.isNotBlank() }
        val folder = positional.getOrNull(0)
        val test = positional.getOrNull(1) ?: env["TEST_NAME"]?.takeIf { it.isNotBlank() }

        val base = if (folder != null) Paths.get(folder) else defaultBase
        val (inName, outName) =
            if (test != null) "$test-input" to "$test-output"
            else "input.txt" to "output.txt"
        return Spec(folder, test, base.resolve(inName), base.resolve(outName))
    }

    /**
     * Ensures the node folder + input file exist, truncates+opens the output file, and
     * tees every [MarketLogger] line into it. Returns the input path for the CLI loop
     * to replay at startup.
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
