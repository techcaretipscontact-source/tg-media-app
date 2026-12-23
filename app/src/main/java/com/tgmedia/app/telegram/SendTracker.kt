package com.tgmedia.app.telegram

import android.os.Handler
import android.os.Looper
import org.drinkless.tdlib.TdApi

/**
 * SendMessage only returns a temporary "pending" message. This waits for Telegram to say
 * whether it was really sent. onDone is called exactly once: (true, null) or (false, reason).
 */
object SendTracker {
    private const val TIMEOUT_MS = 120_000L
    private const val TIMEOUT_MESSAGE =
        "Telegram has not confirmed the send yet. Check your connection, then check the config channel before saving again."

    private val lock = Any()
    private val handler = Handler(Looper.getMainLooper())
    private val waiting = HashMap<String, (Boolean, String?) -> Unit>()
    // Results that arrived before anyone started waiting for them (value null = success).
    private val early = HashMap<String, String?>()

    private fun key(chatId: Long, messageId: Long) = "$chatId:$messageId"

    fun await(message: TdApi.Message, onDone: (Boolean, String?) -> Unit) {
        if (message.sendingState == null) {
            onDone(true, null)
            return
        }
        val k = key(message.chatId, message.id)
        synchronized(lock) {
            if (early.containsKey(k)) {
                val error = early.remove(k)
                onDone(error == null, error)
                return
            }
            waiting[k] = onDone
        }
        handler.postDelayed({
            val callback = synchronized(lock) { waiting.remove(k) }
            callback?.invoke(false, TIMEOUT_MESSAGE)
        }, TIMEOUT_MS)
    }

    fun finished(chatId: Long, oldMessageId: Long, error: String?) {
        val k = key(chatId, oldMessageId)
        val callback = synchronized(lock) {
            val c = waiting.remove(k)
            if (c == null) {
                if (early.size > 50) early.clear()
                early[k] = error
            }
            c
        }
        callback?.invoke(error == null, error)
    }
}
