package io.github.luka380.peermarket.node

import io.github.luka380.peermarket.node.config.Address
import io.github.luka380.peermarket.node.config.ConfigError
import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.node.control.ControlCommand
import io.github.luka380.peermarket.node.discovery.BootstrapServer
import io.github.luka380.peermarket.shared.control.ControlAddress
import kotlinx.coroutines.runBlocking
import java.net.BindException
import java.net.UnknownHostException
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.system.exitProcess

private val usage =
    """
    peermarket [settings.env] [--commands <file>]  run a node; reads node.env if no settings are named
    peermarket bootstrap [<host>:]<port> [<file>]  run a bootstrap server, which keeps its contacts in the file
    peermarket ctl [--at <host>:<port>] <command>  send a command to a running node, by default at 127.0.0.1:7901
    """.trimIndent()

/** Exit code of a process that was killed. */
private const val CRASHED = 137

fun main(arguments: Array<String>) {
    try {
        when (arguments.firstOrNull()) {
            "bootstrap" -> runBootstrap(arguments.drop(1))
            "ctl" -> exitProcess(runControl(arguments.drop(1)))
            "help", "--help", "-h" -> println(usage)
            else -> runNode(arguments.toList())
        }
    } catch (e: ConfigError) {
        fail(e.message.orEmpty())
    } catch (e: BindException) {
        fail(
            if ("in use" in e.message.orEmpty()) {
                "a port is already in use: ${e.message}"
            } else {
                "cannot listen there, because it is not an address of this machine: ${e.message}"
            },
        )
    } catch (e: UnknownHostException) {
        fail("there is no host named ${e.message}")
    }
}

private fun fail(message: String): Nothing {
    System.err.println("[ERROR] $message")
    exitProcess(2)
}

private fun runBootstrap(arguments: List<String>) {
    if (arguments.size !in 1..2) throw ConfigError(usage)
    val text = arguments.first()
    val address =
        Address.parse(if (':' in text) text else "127.0.0.1:$text") ?: throw ConfigError("$text is not an address")
    BootstrapServer(address.host, address.port, arguments.getOrNull(1)?.let(Path::of), {
        println("[NODE] $it")
    }).start()
    println("[NODE] bootstrap server listens on $address")
}

private fun runControl(arguments: List<String>): Int {
    val elsewhere = arguments.firstOrNull() == "--at"
    val text = if (elsewhere) arguments.getOrNull(1).orEmpty() else "127.0.0.1:7901"
    val address = Address.parse(text) ?: throw ConfigError("\"$text\" is not an address")
    val words = if (elsewhere) arguments.drop(2) else arguments
    if (words.isEmpty()) throw ConfigError(usage)
    // The shell has removed the quotes, the node needs them.
    val command = if (words.size == 1) words.single() else words.joinToString(" ") { if (' ' in it) "\"$it\"" else it }
    return runBlocking { ControlCommand.run(ControlAddress(address.host, address.port), command, print = ::println) }
}

private fun runNode(arguments: List<String>) {
    val options = arguments.toMutableList()
    val commandsAt = options.indexOf("--commands")
    val commands =
        if (commandsAt < 0) {
            emptyList()
        } else {
            options.removeAt(commandsAt)
            val file = Path.of(options.getOrNull(commandsAt) ?: throw ConfigError(usage))
            options.removeAt(commandsAt)
            if (!file.exists()) throw ConfigError("there is no file $file")
            file.readLines().filter { it.isNotBlank() }
        }
    if (options.size > 1 || options.any { it.startsWith("-") }) throw ConfigError(usage)
    val file = options.firstOrNull()?.let(Path::of) ?: Path.of("node.env").takeIf { it.exists() }
    val process =
        NodeProcess(
            NodeConfig.load(file, System.getenv()),
            onStop = { thread { exitProcess(0) } },
            onCrash = { Runtime.getRuntime().halt(CRASHED) },
            onMistake = { System.err.println("[ERROR] mistake in the program: ${it.stackTraceToString()}") },
        )
    process.node.log.listen(::println)
    process.start(commands)
    generateSequence(::readlnOrNull).filter { it.isNotBlank() }.forEach(process::type)
    // Goes on without a console too, until "stop" or a signal ends the process.
    Thread.currentThread().join()
}
