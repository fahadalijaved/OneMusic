package com.fahadali.onemusic.engine.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A value the app shares while it runs but never stores (the audio session id, whether a full-screen view is open, and the like).
 * Settings live in [com.fahadali.onemusic.engine.settings.SettingsStore]; these start at [initial] in every process.
 */
class RuntimeKey<T>(val name: String, val initial: T) {
    override fun toString() = "RuntimeKey($name)"
}

/**
 * The bus for [RuntimeKey] values, next to the settings store: one [StateFlow] per key, created on first use. It holds no keys of its
 * own yet; each feature declares the ones it publishes.
 */
class RuntimeState {

    private val lock = Any()
    private val flows = HashMap<RuntimeKey<*>, MutableStateFlow<*>>()

    fun <T> flow(key: RuntimeKey<T>): StateFlow<T> = state(key).asStateFlow()

    operator fun <T> get(key: RuntimeKey<T>): T = state(key).value

    operator fun <T> set(key: RuntimeKey<T>, value: T) {
        state(key).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> state(key: RuntimeKey<T>): MutableStateFlow<T> = synchronized(lock) {
        flows.getOrPut(key) { MutableStateFlow(key.initial) } as MutableStateFlow<T>
    }
}
