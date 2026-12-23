/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.graphics.drawable.Icon

/** One message inside a conversation. sender == null means "self". */
data class ChatMessage(
    val text: String,
    val sender: String?,
    val timestamp: Long,
)

enum class ConversationType {
    UNKNOWN,
    DIRECT,
    GROUP,
    QZONE,
    QZONE_SPECIAL,
    BINDING,
}

/**
 * Learned public routing payload captured transiently from QQ/TIM's own contentIntent
 * completion callback. Never written to logs, SharedPreferences, or diagnostic reports.
 *
 * Preserves all ShortcutInfo-persistable primitive extras (such as NT QQ's key_chat_type,
 * key_peerId, uin, uintype, uinname, key_chat_name, open_chatfragment, fragment_id, etc.)
 * so QQ/TIM loads the actual conversation messages and title inside the bubble window.
 */
data class LearnedQqRoute(
    val sourceApp: QqSourceApp,
    val uin: String,
    val uinType: Int? = null,
    val peerId: String? = null,
    val targetClass: String? = null,
    val action: String? = null,
    val dataUri: String? = null,
    val extras: Map<String, Any> = emptyMap(),
) {
    val stableIdentityKey: String
        get() = buildString {
            append(sourceApp.wireName)
            append("|uin:")
            append(uin)
            if (uinType != null) append("|type:").append(uinType)
            if (!peerId.isNullOrEmpty()) append("|peer:").append(peerId)
            val chatType = extras[ShortcutTargetCore.EXTRA_CHAT_TYPE]
            if (chatType != null) append("|chatType:").append(chatType)
            val peerUid = extras[ShortcutTargetCore.EXTRA_PEER_UID]
                ?: extras[ShortcutTargetCore.EXTRA_UID]
            if (peerUid != null) append("|uid:").append(peerUid)
            if (!dataUri.isNullOrEmpty()) append("|uri:").append(dataUri)
        }
}

/**
 * One active QQ/TIM conversation tracked in process memory.
 *
 * Unlike WeChat, QQ and TIM often reuse a single notification ID across multiple
 * contacts. Therefore QNE keys conversations by a deterministic notification ID
 * derived from (sourceApp, conversationType, conversationKey).
 */
class Conversation(
    val nid: Int,
    val sourceUserId: Int,
    val sourceApp: QqSourceApp = QqSourceApp.QQ,
    val conversationKey: String = "",
) {
    var title: String = ""
    var type: ConversationType = ConversationType.UNKNOWN
    var isSpecial: Boolean = false
    var smallIcon: Icon? = null
    var originalLargeIcon: Icon? = null
        private set
    var processedLargeIcon: Icon? = null
        private set

    fun updateLargeIcon(context: Context, icon: Icon, circularEnabled: Boolean) {
        originalLargeIcon = icon
        processedLargeIcon = if (circularEnabled) AvatarIconProcessor.circularize(context, icon) else null
        shortcutPushed = false
    }

    fun rebuildLargeIcon(context: Context, circularEnabled: Boolean) {
        processedLargeIcon = if (circularEnabled) {
            originalLargeIcon?.let { AvatarIconProcessor.circularize(context, it) }
        } else {
            null
        }
        shortcutPushed = false
    }

    fun displayLargeIcon(circularEnabled: Boolean): Icon? =
        if (CircularAvatarPolicy.useProcessed(circularEnabled, processedLargeIcon != null)) {
            processedLargeIcon
        } else {
            originalLargeIcon
        }

    var contentIntent: PendingIntent? = null
    var snapshotToken: String = java.util.UUID.randomUUID().toString()
    var routeToken: String = java.util.UUID.randomUUID().toString()

    /** Stable system identity, persisted as an irreversible HMAC output. */
    var conversationStableId: String = ""
    var conversationIdentityKind: ConversationIdentityStore.Kind =
        ConversationIdentityStore.Kind.TEMPORARY
    var sourceIdentity: String? = null
    var autoLearningConsidered: Boolean = false
    var notificationKey: String? = null
    var notificationPostTime: Long = 0L
    var learnedRoute: LearnedQqRoute? = null

    /** True only after a real QQ/TIM post observed while direct chat was enabled. */
    var directChatEligible: Boolean = false
    var learningStatus: String = "尚未学习当前通知"

    fun isCurrentSnapshot(token: String, key: String?, pi: PendingIntent?): Boolean =
        ConversationStore.get(nid, sourceUserId) === this &&
            snapshotToken == token &&
            notificationKey == key &&
            key != null &&
            contentIntent === pi

    fun continues(key: String, identity: String?): Boolean =
        ConversationStore.get(nid, sourceUserId) === this &&
            notificationKey == key &&
            sourceIdentity == identity

    fun replaceSnapshot(key: String, postTime: Long, pi: PendingIntent?, identity: String? = null) {
        val continuous = continues(key, identity)
        snapshotToken = java.util.UUID.randomUUID().toString()
        if (!continuous) {
            routeToken = java.util.UUID.randomUUID().toString()
            learnedRoute = null
            autoLearningConsidered = false
            learningStatus = "新会话：尚未学习"
            shortcutPushed = false
        }
        notificationKey = key
        sourceIdentity = identity
        notificationPostTime = postTime
        contentIntent = pi
    }

    var shortcutPushed: Boolean = false
    var replyPendingIntent: PendingIntent? = null
    var replyRemoteInputs: List<RemoteInput> = emptyList()
    var replySourceAction: Notification.Action? = null
    var readPendingIntent: PendingIntent? = null
    var readSourceAction: Notification.Action? = null
    var lastCounter: Int = -1
    val messages: MutableList<ChatMessage> = mutableListOf()
}

object ConversationStore {
    private data class Key(val sourceUserId: Int, val nid: Int)
    private val map = HashMap<Key, Conversation>()

    private fun normalizedUserId(sourceUserId: Int, currentUserId: Int?): Int {
        if (sourceUserId >= 0) return sourceUserId
        return UserIsolationPolicy.normalizeSourceUserId(
            sourceUserId,
            requireNotNull(currentUserId) { "currentUserId is required for an unknown source user" },
        )
    }

    fun getOrCreate(
        nid: Int,
        title: String,
        sourceUserId: Int,
        sourceApp: QqSourceApp = QqSourceApp.QQ,
        conversationKey: String = title,
        currentUserId: Int? = null,
    ): Conversation {
        val normalizedUserId = normalizedUserId(sourceUserId, currentUserId)
        val key = Key(normalizedUserId, nid)
        val existing = map[key]
        if (existing != null && (existing.title != title || existing.sourceApp != sourceApp)) {
            remove(nid, normalizedUserId)
            val fresh = Conversation(nid, normalizedUserId, sourceApp, conversationKey)
            fresh.title = title
            map[key] = fresh
            return fresh
        }
        return existing ?: Conversation(nid, normalizedUserId, sourceApp, conversationKey).also {
            it.title = title
            map[key] = it
        }
    }

    fun get(nid: Int, sourceUserId: Int): Conversation? = map[Key(sourceUserId, nid)]

    fun remove(nid: Int, sourceUserId: Int) {
        map.remove(Key(sourceUserId, nid))?.invalidate()
    }

    fun removeBySourceApp(sourceUserId: Int, sourceApp: QqSourceApp): List<Conversation> {
        val removed = map.values.filter { it.sourceUserId == sourceUserId && it.sourceApp == sourceApp }
        removed.forEach { conv ->
            map.remove(Key(conv.sourceUserId, conv.nid))
            conv.invalidate()
        }
        return removed
    }

    fun removeByNotificationKey(sourceUserId: Int, notificationKey: String): List<Conversation> {
        val removed = map.values.filter {
            it.sourceUserId == sourceUserId && it.notificationKey == notificationKey
        }
        removed.forEach { conv ->
            map.remove(Key(conv.sourceUserId, conv.nid))
            conv.invalidate()
        }
        return removed
    }

    private fun Conversation.invalidate() {
        learnedRoute = null
        contentIntent = null
        snapshotToken = java.util.UUID.randomUUID().toString()
    }

    fun all(): List<Conversation> = map.values.toList()

    fun allForUser(sourceUserId: Int): List<Conversation> =
        map.values.filter { it.sourceUserId == sourceUserId }

    fun removeOtherUsers(currentUserId: Int): List<Conversation> {
        val removed = map.values.filter { it.sourceUserId != currentUserId }
        removed.forEach { conv ->
            map.remove(Key(conv.sourceUserId, conv.nid))
            conv.invalidate()
        }
        return removed
    }

    fun clear() {
        map.values.toList().forEach { remove(it.nid, it.sourceUserId) }
    }
}
