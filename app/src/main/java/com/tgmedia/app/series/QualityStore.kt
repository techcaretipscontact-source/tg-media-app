package com.tgmedia.app.series

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class QualityVariant(val messageId: Long, val label: String)

/** Which posts are the same video in other qualities. The key is the main video's message id. */
object QualityStore {
    var sets by mutableStateOf<Map<Long, List<QualityVariant>>>(emptyMap())
        private set
    private var copies by mutableStateOf<Set<Long>>(emptySet())

    fun replaceAll(map: Map<Long, List<QualityVariant>>) {
        val clean = map.filterValues { it.size > 1 }
        sets = clean
        copies = clean.flatMap { (main, list) -> list.map { it.messageId }.filter { it != main } }.toSet()
    }

    fun put(main: Long, list: List<QualityVariant>) = replaceAll(sets + (main to list))

    /** True for an extra quality post, which lists must not show as its own video. */
    fun isCopy(messageId: Long): Boolean = messageId in copies
}
