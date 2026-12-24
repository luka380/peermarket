package io.github.luka380.peermarket.ui.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.consumeAsFlow

/**
 * MVI store. Holds the single [StateFlow] of [State] and a one-shot [Event]
 * channel. Effect handlers (e.g. WebSocketEffectHandler) subscribe via
 * [registerEffectHandler] and translate [SideEffect]s back into [Action]s.
 */
class Store(
    initial: State = State(),
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
) {
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _events = Channel<Event>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events = _events.consumeAsFlow()

    private val effectHandlers = mutableListOf<(SideEffect) -> Unit>()

    fun registerEffectHandler(handler: (SideEffect) -> Unit) {
        effectHandlers += handler
    }

    fun dispatch(intent: Intent) {
        val (next, effects) = Reducer.applyIntent(_state.value, intent)
        _state.value = next
        deliver(effects)
    }

    fun submit(action: Action) {
        val (next, effects) = Reducer.applyAction(_state.value, action)
        _state.value = next
        deliver(effects)
    }

    private fun deliver(effects: List<SideEffect>) {
        for (effect in effects) {
            if (effect is SideEffect.EmitEvent) {
                _events.trySend(effect.event)
            } else {
                effectHandlers.forEach { it(effect) }
            }
        }
    }
}
