package io.github.luka380.peermarket.node.control

import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.Done
import io.github.luka380.peermarket.shared.protocol.LogLine
import io.github.luka380.peermarket.shared.protocol.RunCommand
import java.io.IOException

/** `ctl`: sends one command to a running node and prints what the node prints until it is done. */
object ControlCommand {
    /** Returns the exit code. */
    suspend fun run(address: ControlAddress, command: String, print: (String) -> Unit): Int {
        var result: Done? = null
        try {
            ControlClient().use { client ->
                client.open(address) {
                    send(RunCommand(1, command))
                    while (result == null) {
                        when (val event = next() ?: break) {
                            is LogLine -> print(event.text)
                            is Done -> result = event
                            else -> Unit
                        }
                    }
                }
            }
        } catch (_: IOException) {
            print("[ERROR] no node answers at $address")
            return 1
        }
        val done = result
        if (done != null) return if (done.error == null) 0 else 1
        // After "stop" the node may be gone before it can answer.
        if (command.trim() == "stop") return 0
        print("[ERROR] the node at $address has ended the connection before the command was finished")
        return 1
    }
}
