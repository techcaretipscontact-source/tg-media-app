package com.tgmedia.app.config

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ConfigRepository {
    private val _overrides = MutableStateFlow<Map<Long, MediaOverride>>(emptyMap())
    val overrides: StateFlow<Map<Long, MediaOverride>> = _overrides.asStateFlow()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    fun refresh() {
        // Standard build: no config channel, nothing to load.
    }

    fun submitTextOverride(targetMessageId: Long, title: String, onDone: (Boolean, String?) -> Unit) {
        onDone(false, "Not available in this build")
    }

    fun submitPhotoOverride(targetMessageId: Long, title: String, localImagePath: String, onDone: (Boolean, String?) -> Unit) {
        onDone(false, "Not available in this build")
    }
}
