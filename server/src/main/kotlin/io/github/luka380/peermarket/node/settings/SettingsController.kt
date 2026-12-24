package io.github.luka380.peermarket.node.settings

/** stdin-facing adapter: `set <key> <value>` and `get [key]`. */
class SettingsController(private val registry: SettingsRegistry) {

    fun set(key: String, value: String) {
        registry.set(key, value)
            .onFailure { System.err.println("[NODE-BOOT] set failed: ${it.message}") }
    }

    fun get(key: String?) {
        val snap = registry.snapshot()
        if (key == null) snap.forEach { (k, v) -> println("$k=$v") }
        else println("$key=${snap[key] ?: "(unknown)"}")
    }
}
