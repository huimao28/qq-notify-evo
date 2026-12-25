/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Pure, Android-free parser for QQ and TIM notification payloads.
 *
 * Supports classic QQ / TIM ticker-driven formats (including merged multi-contact
 * notifications), special-care markers, QZone updates, linked QQ accounts, hidden
 * detail summaries, and modern NT QQ notifications where tickerText may be absent.
 */
sealed class ParsedQqNotification {
    abstract val sourceApp: QqSourceApp

    data class HiddenMessage(override val sourceApp: QqSourceApp) : ParsedQqNotification()

    data class PrivateMessage(
        override val sourceApp: QqSourceApp,
        val sender: String,
        val message: String,
        val special: Boolean,
        val unreadCount: Int,
        val explicitCount: Boolean = false,
        val mergedMultiContact: Boolean = false,
    ) : ParsedQqNotification()

    data class GroupMessage(
        override val sourceApp: QqSourceApp,
        val groupName: String,
        val sender: String,
        val message: String,
        val special: Boolean,
        val unreadCount: Int,
        val explicitCount: Boolean = false,
        val mergedMultiContact: Boolean = false,
    ) : ParsedQqNotification()

    data class QZoneMessage(
        override val sourceApp: QqSourceApp,
        val content: String,
        val unreadCount: Int,
        val explicitCount: Boolean = false,
    ) : ParsedQqNotification()

    data class QZoneSpecialPost(
        override val sourceApp: QqSourceApp,
        val content: String,
    ) : ParsedQqNotification()

    data class BindingAccountMessage(
        override val sourceApp: QqSourceApp,
        val sender: String,
        val message: String,
        val unreadCount: Int,
        val explicitCount: Boolean = false,
    ) : ParsedQqNotification()
}

object QqNotificationParser {
    private val HIDDEN_QQ_TICKER = Regex("""^QQ[:：]\s*你收到了(\d+)条新消息$""")
    private val HIDDEN_TEXT = Regex("""^你收到了(\d+)条新消息$""")
    private val MERGED_MULTI_CONTACT_TEXT = Regex("""^有\s*\d+\s*个联系人给你发过来(\d+)条新消息$""")

    // QZone
    private val QZONE_TITLE = Regex("""^QQ空间动态(?:[(（]共(\d+)条未读[)）])?$""")
    private val QZONE_SPECIAL_PREFIX = Regex("""^(?:【特别关心】|\[特别关心])""")

    // Binding / linked QQ account
    private val QQ_BINDING_TICKER = Regex("""^关联QQ号-(.+?):([\s\S]+)$""")
    private val BINDING_TITLE = Regex("""^关联QQ号(?:\s*[(（](\d+)条新消息[)）])?$""")
    private val BINDING_CONTENT_SENDER = Regex("""^(.+?):([\s\S]+)$""")

    // Classic QQ group & private patterns
    private val QQ_GROUP_TICKER = Regex(
        """^(?<group>.+?)(?:[(（](?<num>\d+)条新消息[)）])?:\s*(?<sp>\[(?:特别关心|特别关注)])?(?<sender>.+?):\s*(?<msg>[\s\S]+)$"""
    )
    private val QQ_GROUP_CONTENT = Regex(
        """^(?<sp>\[(?:特别关心|特别关注|有关注的内容)])?(?<sender>.+?):\s*(?<msg>[\s\S]+)$"""
    )
    private val QQ_PRIVATE_TICKER = Regex(
        """^(?<sp>\[特别关心])?(?<sender>.+?)(?:[(（](?<num>\d+)条新消息[)）])?:\s*(?<msg>[\s\S]+)$"""
    )

    // Classic TIM group & private patterns
    private val TIM_GROUP_TICKER = Regex("""^(?<sender>.+?)\((?<group>.+?)\):(?<msg>[\s\S]+)$""")
    private val TIM_TITLE_WITH_COUNT = Regex("""^(?<sp>\[特别关心])?(?<name>.+?)(?:\s*[(（](?<num>\d+)条新消息[)）])?$""")
    private val TIM_GROUP_CONTENT = Regex("""^(?<sp>\[(?:有关注的内容|特别关心|特别关注)])?(?<sender>.+?):\s*(?<msg>[\s\S]+)$""")

    // Leading counter like "[2条]" used by newer NT QQ builds
    private val LEADING_COUNTER = Regex("""^\[(\d+)条?]\s*([\s\S]+)$""")
    private val SPECIAL_MARKER = Regex("""^(\[(?:特别关心|特别关注|有关注的内容)])\s*([\s\S]+)$""")

    private val GENERIC_TITLES = setOf("QQ", "TIM", "QQ空间动态", "关联QQ号")

    fun parse(
        sourceApp: QqSourceApp,
        title: String?,
        content: String?,
        ticker: String?,
    ): ParsedQqNotification? {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cleanContent = content?.takeIf { it.isNotEmpty() } ?: return null
        val cleanTicker = ticker?.takeIf { it.isNotEmpty() }

        return when (sourceApp) {
            QqSourceApp.QQ -> parseQq(cleanTitle, cleanContent, cleanTicker)
            QqSourceApp.TIM -> parseTim(cleanTitle, cleanContent, cleanTicker)
        }
    }

    private fun parseQq(title: String, content: String, ticker: String?): ParsedQqNotification? {
        if (isQqHidden(title, content, ticker)) {
            return ParsedQqNotification.HiddenMessage(QqSourceApp.QQ)
        }
        parseQZone(QqSourceApp.QQ, title, content)?.let { return it }

        val mergedMultiContact = MERGED_MULTI_CONTACT_TEXT.matches(content)

        if (ticker != null) {
            parseQqBinding(title, content, ticker)?.let { return it }
            parseQqGroupWithTicker(content, ticker, mergedMultiContact)?.let { return it }
            parseQqPrivateWithTicker(title, content, ticker, mergedMultiContact)?.let { return it }
        }

        // Fallback for newer NT QQ builds where tickerText is omitted or non-classic.
        if (!mergedMultiContact) {
            parseModernFallback(QqSourceApp.QQ, title, content)?.let { return it }
        }
        return null
    }

    private fun parseTim(title: String, content: String, ticker: String?): ParsedQqNotification? {
        if (isTimHidden(title, content, ticker)) {
            return ParsedQqNotification.HiddenMessage(QqSourceApp.TIM)
        }
        val mergedMultiContact = MERGED_MULTI_CONTACT_TEXT.matches(content)

        parseTimBinding(title, content, ticker)?.let { return it }
        if (ticker != null) {
            parseTimGroupWithTicker(title, content, ticker, mergedMultiContact)?.let { return it }
            parseTimPrivateWithTicker(title, content, ticker, mergedMultiContact)?.let { return it }
        }
        if (!mergedMultiContact) {
            parseModernFallback(QqSourceApp.TIM, title, content)?.let { return it }
        }
        return null
    }

    private fun isQqHidden(title: String, content: String, ticker: String?): Boolean {
        if (ticker != null && HIDDEN_QQ_TICKER.matches(ticker)) return true
        return title == "QQ" && HIDDEN_TEXT.matches(content)
    }

    private fun isTimHidden(title: String, content: String, ticker: String?): Boolean {
        if (title != "TIM") return false
        return (ticker != null && HIDDEN_TEXT.matches(ticker)) || HIDDEN_TEXT.matches(content)
    }

    private fun parseQZone(sourceApp: QqSourceApp, title: String, content: String): ParsedQqNotification? {
        val match = QZONE_TITLE.matchEntire(title) ?: return null
        val count = match.groupValues.getOrNull(1)?.toIntOrNull()
        return if (count == null && QZONE_SPECIAL_PREFIX.containsMatchIn(content)) {
            ParsedQqNotification.QZoneSpecialPost(sourceApp = sourceApp, content = content)
        } else {
            ParsedQqNotification.QZoneMessage(
                sourceApp = sourceApp,
                content = content,
                unreadCount = count ?: 1,
                explicitCount = count != null,
            )
        }
    }

    private fun parseQqBinding(
        title: String,
        content: String,
        ticker: String,
    ): ParsedQqNotification.BindingAccountMessage? {
        val tickerMatch = QQ_BINDING_TICKER.matchEntire(ticker) ?: return null
        val sender = tickerMatch.groupValues[1].trim()
        val body = tickerMatch.groupValues[2]
        if (sender.isEmpty() || body.isEmpty()) return null

        val explicit = when {
            title == "QQ" -> MERGED_MULTI_CONTACT_TEXT.matchEntire(content)?.groupValues?.getOrNull(1)?.toIntOrNull()
            else -> BINDING_TITLE.matchEntire(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
        return ParsedQqNotification.BindingAccountMessage(
            sourceApp = QqSourceApp.QQ,
            sender = sender,
            message = body,
            unreadCount = explicit ?: 1,
            explicitCount = explicit != null,
        )
    }

    private fun parseTimBinding(
        title: String,
        content: String,
        ticker: String?,
    ): ParsedQqNotification.BindingAccountMessage? {
        val titleMatch = BINDING_TITLE.matchEntire(title)
        if (titleMatch != null) {
            val count = titleMatch.groupValues.getOrNull(1)?.toIntOrNull()
            val textMatch = BINDING_CONTENT_SENDER.matchEntire(content)
            if (textMatch != null) {
                val sender = textMatch.groupValues[1].trim()
                val body = textMatch.groupValues[2]
                if (sender.isNotEmpty() && body.isNotEmpty()) {
                    return ParsedQqNotification.BindingAccountMessage(
                        sourceApp = QqSourceApp.TIM,
                        sender = sender,
                        message = body,
                        unreadCount = count ?: 1,
                        explicitCount = count != null,
                    )
                }
            }
        }
        if (ticker != null) {
            val tickerMatch = QQ_BINDING_TICKER.matchEntire(ticker) ?: return null
            val sender = tickerMatch.groupValues[1].trim()
            val body = tickerMatch.groupValues[2]
            if (sender.isNotEmpty() && body.isNotEmpty()) {
                val count = MERGED_MULTI_CONTACT_TEXT.matchEntire(content)?.groupValues?.getOrNull(1)?.toIntOrNull()
                return ParsedQqNotification.BindingAccountMessage(
                    sourceApp = QqSourceApp.TIM,
                    sender = sender,
                    message = body,
                    unreadCount = count ?: 1,
                    explicitCount = count != null,
                )
            }
        }
        return null
    }

    private fun parseQqGroupWithTicker(
        content: String,
        ticker: String,
        mergedMultiContact: Boolean,
    ): ParsedQqNotification.GroupMessage? {
        val tickerMatch = QQ_GROUP_TICKER.matchEntire(ticker) ?: return null
        val groupName = tickerMatch.groups["group"]?.value?.trim().orEmpty()
        val sender = tickerMatch.groups["sender"]?.value?.trim().orEmpty()
        if (groupName.isEmpty() || sender.isEmpty()) return null

        val tickerNum = tickerMatch.groups["num"]?.value?.toIntOrNull()
        val tickerSpecial = tickerMatch.groups["sp"] != null
        val tickerMsg = tickerMatch.groups["msg"]?.value.orEmpty()

        return if (mergedMultiContact) {
            if (tickerMsg.isEmpty()) return null
            ParsedQqNotification.GroupMessage(
                sourceApp = QqSourceApp.QQ,
                groupName = groupName,
                sender = sender,
                message = tickerMsg,
                special = tickerSpecial,
                unreadCount = tickerNum ?: 1,
                explicitCount = tickerNum != null,
                mergedMultiContact = true,
            )
        } else {
            val contentMatch = QQ_GROUP_CONTENT.matchEntire(content) ?: return null
            val contentMsg = contentMatch.groups["msg"]?.value ?: return null
            val contentSpecial = contentMatch.groups["sp"] != null
            ParsedQqNotification.GroupMessage(
                sourceApp = QqSourceApp.QQ,
                groupName = groupName,
                sender = sender,
                message = contentMsg,
                special = tickerSpecial || contentSpecial,
                unreadCount = tickerNum ?: 1,
                explicitCount = tickerNum != null,
                mergedMultiContact = false,
            )
        }
    }

    private fun parseQqPrivateWithTicker(
        title: String,
        content: String,
        ticker: String,
        mergedMultiContact: Boolean,
    ): ParsedQqNotification.PrivateMessage? {
        val tickerMatch = QQ_PRIVATE_TICKER.matchEntire(ticker) ?: return null
        val sender = tickerMatch.groups["sender"]?.value?.trim().orEmpty()
        if (sender.isEmpty()) return null
        // Guard against misclassifying a generic QQ system ticker like "QQ: ..."
        if (sender == "QQ" && title == "QQ" && !mergedMultiContact) return null

        val tickerSpecial = tickerMatch.groups["sp"] != null || title.startsWith("[特别关心]")
        val tickerNum = tickerMatch.groups["num"]?.value?.toIntOrNull()
        val titleNum = TIM_TITLE_WITH_COUNT.matchEntire(title)?.groups?.get("num")?.value?.toIntOrNull()
        val count = tickerNum ?: titleNum
        val body = if (mergedMultiContact) {
            tickerMatch.groups["msg"]?.value.orEmpty()
        } else {
            content
        }
        if (body.isEmpty()) return null

        return ParsedQqNotification.PrivateMessage(
            sourceApp = QqSourceApp.QQ,
            sender = sender,
            message = body,
            special = tickerSpecial,
            unreadCount = count ?: 1,
            explicitCount = count != null,
            mergedMultiContact = mergedMultiContact,
        )
    }

    private fun parseTimGroupWithTicker(
        title: String,
        content: String,
        ticker: String,
        mergedMultiContact: Boolean,
    ): ParsedQqNotification.GroupMessage? {
        val tickerMatch = TIM_GROUP_TICKER.matchEntire(ticker) ?: return null
        val sender = tickerMatch.groups["sender"]?.value?.trim().orEmpty()
        val tickerGroup = tickerMatch.groups["group"]?.value?.trim().orEmpty()
        val tickerMsg = tickerMatch.groups["msg"]?.value.orEmpty()
        if (sender.isEmpty() || tickerGroup.isEmpty()) return null

        if (mergedMultiContact) {
            if (tickerMsg.isEmpty()) return null
            return ParsedQqNotification.GroupMessage(
                sourceApp = QqSourceApp.TIM,
                groupName = tickerGroup,
                sender = sender,
                message = tickerMsg,
                special = false,
                unreadCount = 1,
                explicitCount = false,
                mergedMultiContact = true,
            )
        }

        val titleMatch = TIM_TITLE_WITH_COUNT.matchEntire(title) ?: return null
        val contentMatch = TIM_GROUP_CONTENT.matchEntire(content) ?: return null
        val groupName = titleMatch.groups["name"]?.value?.trim().orEmpty().ifEmpty { tickerGroup }
        val num = titleMatch.groups["num"]?.value?.toIntOrNull()
        val text = contentMatch.groups["msg"]?.value ?: return null
        val special = contentMatch.groups["sp"] != null

        return ParsedQqNotification.GroupMessage(
            sourceApp = QqSourceApp.TIM,
            groupName = groupName,
            sender = sender,
            message = text,
            special = special,
            unreadCount = num ?: 1,
            explicitCount = num != null,
            mergedMultiContact = false,
        )
    }

    private fun parseTimPrivateWithTicker(
        title: String,
        content: String,
        ticker: String,
        mergedMultiContact: Boolean,
    ): ParsedQqNotification.PrivateMessage? {
        if (mergedMultiContact) {
            val tickerMatch = QQ_PRIVATE_TICKER.matchEntire(ticker) ?: return null
            val sender = tickerMatch.groups["sender"]?.value?.trim().orEmpty()
            val body = tickerMatch.groups["msg"]?.value.orEmpty()
            if (sender.isEmpty() || body.isEmpty()) return null
            return ParsedQqNotification.PrivateMessage(
                sourceApp = QqSourceApp.TIM,
                sender = sender,
                message = body,
                special = tickerMatch.groups["sp"] != null,
                unreadCount = 1,
                explicitCount = false,
                mergedMultiContact = true,
            )
        }
        val titleMatch = TIM_TITLE_WITH_COUNT.matchEntire(title) ?: return null
        val sender = titleMatch.groups["name"]?.value?.trim().orEmpty()
        if (sender.isEmpty() || sender == "TIM") return null
        val special = titleMatch.groups["sp"] != null
        val num = titleMatch.groups["num"]?.value?.toIntOrNull()
        return ParsedQqNotification.PrivateMessage(
            sourceApp = QqSourceApp.TIM,
            sender = sender,
            message = content,
            special = special,
            unreadCount = num ?: 1,
            explicitCount = num != null,
            mergedMultiContact = false,
        )
    }

    private fun parseModernFallback(
        sourceApp: QqSourceApp,
        title: String,
        content: String,
    ): ParsedQqNotification? {
        if (title in GENERIC_TITLES) return null
        val titleMatch = TIM_TITLE_WITH_COUNT.matchEntire(title) ?: return null
        val titleSpecial = titleMatch.groups["sp"] != null
        val cleanName = titleMatch.groups["name"]?.value?.trim().orEmpty()
        if (cleanName.isEmpty() || cleanName in GENERIC_TITLES) return null
        val titleNum = titleMatch.groups["num"]?.value?.toIntOrNull()

        var body = content
        var counterNum: Int? = null
        LEADING_COUNTER.matchEntire(body)?.let { match ->
            val parsedCount = match.groupValues[1].toIntOrNull()
            if (parsedCount != null && parsedCount >= 2) {
                counterNum = parsedCount
                body = match.groupValues[2]
            }
        }
        var bodySpecial = false
        SPECIAL_MARKER.matchEntire(body)?.let { match ->
            bodySpecial = true
            body = match.groupValues[2]
        }

        val count = titleNum ?: counterNum
        val colonIdx = body.indexOf(": ")
        if (colonIdx > 0) {
            val candidateSender = body.substring(0, colonIdx).trim()
            val candidateMsg = body.substring(colonIdx + 2)
            if (candidateSender.isNotEmpty() && candidateSender != cleanName && candidateMsg.isNotEmpty()) {
                return ParsedQqNotification.GroupMessage(
                    sourceApp = sourceApp,
                    groupName = cleanName,
                    sender = candidateSender,
                    message = candidateMsg,
                    special = titleSpecial || bodySpecial,
                    unreadCount = count ?: 1,
                    explicitCount = count != null,
                    mergedMultiContact = false,
                )
            }
        }
        return ParsedQqNotification.PrivateMessage(
            sourceApp = sourceApp,
            sender = cleanName,
            message = body,
            special = titleSpecial || bodySpecial,
            unreadCount = count ?: 1,
            explicitCount = count != null,
            mergedMultiContact = false,
        )
    }
}

/** Deterministic, collision-resistant notification IDs that stay clear of reserved system IDs. */
object QqNotificationIdPolicy {
    private const val MIN_ID = 20_000
    private const val SPAN = 700_000_000

    /**
     * DIRECT and GROUP share one chat scope so group system/recall notices without
     * a "sender: body" prefix map to the same notification ID, identity binding,
     * and avatar cache entry as normal messages from the same group.
     */
    fun identityScope(type: ConversationType): String = when (type) {
        ConversationType.DIRECT, ConversationType.GROUP -> "CHAT"
        else -> type.name
    }

    /**
     * Once a conversation has been identified as GROUP, a subsequent system/recall
     * notification parsed as DIRECT must keep the conversation as GROUP rather than
     * demoting it back to a private chat.
     */
    fun mergeConversationType(existing: ConversationType, incoming: ConversationType): ConversationType =
        if (existing == ConversationType.GROUP && incoming == ConversationType.DIRECT) {
            ConversationType.GROUP
        } else {
            incoming
        }

    fun notificationId(sourceApp: QqSourceApp, type: ConversationType, conversationKey: String): Int {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${sourceApp.wireName}|${identityScope(type)}|$conversationKey".toByteArray(StandardCharsets.UTF_8))
        val raw = ((digest[0].toInt() and 0x7F) shl 24) or
            ((digest[1].toInt() and 0xFF) shl 16) or
            ((digest[2].toInt() and 0xFF) shl 8) or
            (digest[3].toInt() and 0xFF)
        return MIN_ID + (raw % SPAN)
    }
}

/** Keeps per-conversation message archives aligned with explicit QQ unread counts and max size. */
object QqUnreadTrimPolicy {
    const val MAX_HISTORY_MESSAGES = 20

    fun trimInPlace(
        messages: MutableList<ChatMessage>,
        reportedUnreadCount: Int,
        explicitCount: Boolean,
        maxMessages: Int = MAX_HISTORY_MESSAGES,
    ) {
        val limit = if (explicitCount && reportedUnreadCount in 1..maxMessages) {
            reportedUnreadCount
        } else {
            maxMessages
        }
        while (messages.size > limit) {
            messages.removeAt(0)
        }
    }
}
