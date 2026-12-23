package com.tgmedia.app.config

data class MediaOverride(
    val title: String?,
    val thumbnailFileId: Int,
    val thumbCleared: Boolean = false
)
