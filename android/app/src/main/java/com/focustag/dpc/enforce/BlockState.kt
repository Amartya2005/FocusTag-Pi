package com.focustag.dpc.enforce

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-memory mirror of the persisted block set, read on every window change. */
object BlockState {
    data class Active(val packages: Set<String> = emptySet(), val zoneName: String? = null)

    private val _active = MutableStateFlow(Active())
    val active: StateFlow<Active> = _active.asStateFlow()

    /** True while the system has our AccessibilityService bound. */
    @Volatile
    var accessibilityConnected: Boolean = false

    fun set(packages: Set<String>, zoneName: String?) {
        _active.value = Active(packages, zoneName)
    }
}
