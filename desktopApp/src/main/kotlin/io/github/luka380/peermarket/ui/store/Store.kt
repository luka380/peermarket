package io.github.luka380.peermarket.ui.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

/** Holds the state. Everything that changes it comes through [dispatch] or [submit], one after the other. */
class Store(private val perform: (SideEffect) -> Unit) {
    private val mutableState = MutableStateFlow(State())
    private val lastId = AtomicLong()
    val state: StateFlow<State> = mutableState

    fun dispatch(intent: Intent) = apply { Reducer.reduce(it, intent, lastId::incrementAndGet) }

    fun submit(action: Action) = apply { Reducer.reduce(it, action) }

    private fun apply(reduce: (State) -> Step) {
        val step = synchronized(this) { reduce(state.value).also { mutableState.value = it.state } }
        step.effects.forEach(perform)
    }
}
