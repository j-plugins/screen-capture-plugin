package com.github.xepozz.screen.capture.service

data class WindowInfo(
    val id: Int,
    val title: String,
    val ownerName: String,
    val pid: Int,
) {
    val displayLabel: String get() = "$title — $ownerName"
}
