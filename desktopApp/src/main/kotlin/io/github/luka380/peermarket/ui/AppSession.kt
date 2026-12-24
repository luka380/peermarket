package io.github.luka380.peermarket.ui

import io.github.luka380.peermarket.ui.cluster.ClusterConnection
import io.github.luka380.peermarket.ui.store.SideEffect
import io.github.luka380.peermarket.ui.store.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.Closeable

/** Everything behind the window. */
class AppSession : Closeable {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val messages = Channel<String>(Channel.BUFFERED)
    private val connection = ClusterConnection(scope) { store.submit(it) }
    val store: Store = Store(::perform)

    /** Short messages for the person in front of the window. */
    val notices: Flow<String> = messages.receiveAsFlow()

    private fun perform(effect: SideEffect) {
        if (effect is SideEffect.Notify) messages.trySend(effect.text) else connection.perform(effect)
    }

    override fun close() {
        scope.cancel()
        connection.close()
    }
}
