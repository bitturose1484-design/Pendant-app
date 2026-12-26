package com.phoneai.assistant.data

data class ChatMessage(
    val id: Long,
    val text: String,
    val fromUser: Boolean,
    val timestampMs: Long = System.currentTimeMillis(),
)
