package com.skydive.android.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object AgentState {
    private val _status = MutableStateFlow("Ready")
    val status = _status.asStateFlow()
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs = _logs.asStateFlow()

    fun updateStatus(value: String) {
        _status.value = value
    }

    fun log(value: String) {
        _logs.value = (listOf(value) + _logs.value).take(60)
    }
}
