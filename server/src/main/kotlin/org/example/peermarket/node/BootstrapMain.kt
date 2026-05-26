package org.example.peermarket.node

import org.example.peermarket.node.discovery.BootstrapServer

fun main(args: Array<String>) {
    val port = args.firstOrNull()?.toIntOrNull() ?: 7000
    val srv = BootstrapServer(port)
    srv.start()
    println("[NODE-BOOT] bootstrap listening on $port")
    Thread.currentThread().join()
}
