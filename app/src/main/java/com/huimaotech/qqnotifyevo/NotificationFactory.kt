/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.Person as CompatPerson

/** Pure channel routing policy for QQ and TIM notifications. */
object QqChannelPolicy {
    const val CHANNEL_FRIEND = "evo_qq_friend"
    const val CHANNEL_GROUP = "evo_qq_group"
    const val CHANNEL_SPECIAL = "evo_qq_special"
    const val CHANNEL_QZONE = "evo_qq_qzone"
    const val CHANNEL_BINDING = "evo_qq_binding"

    val ALL_PARENT_CHANNELS = listOf(
        CHANNEL_FRIEND,
        CHANNEL_GROUP,
        CHANNEL_SPECIAL,
        CHANNEL_QZONE,
        CHANNEL_BINDING,
    )

    fun parentChannelFor(
        type: ConversationType,
        isSpecial: Boolean,
        specialGroupUsesSpecialChannel: Boolean,
    ): String = when (type) {
        ConversationType.DIRECT -> if (isSpecial) CHANNEL_SPECIAL else CHANNEL_FRIEND
        ConversationType.GROUP -> if (isSpecial && specialGroupUsesSpecialChannel) CHANNEL_SPECIAL else CHANNEL_GROUP
        ConversationType.QZONE, ConversationType.QZONE_SPECIAL -> CHANNEL_QZONE
        ConversationType.BINDING -> CHANNEL_BINDING
        ConversationType.UNKNOWN -> CHANNEL_FRIEND
    }
}

/** Builds evolved QQ/TIM notifications and owns the five parent channels plus conversation sub-channels. */
object NotificationFactory {
    const val CHANNEL_FRIEND = QqChannelPolicy.CHANNEL_FRIEND
    const val CHANNEL_GROUP = QqChannelPolicy.CHANNEL_GROUP
    const val CHANNEL_SPECIAL = QqChannelPolicy.CHANNEL_SPECIAL
    const val CHANNEL_QZONE = QqChannelPolicy.CHANNEL_QZONE
    const val CHANNEL_BINDING = QqChannelPolicy.CHANNEL_BINDING

    const val GROUP_UNIFIED = UnifiedConversationFoldingPolicy.GROUP_KEY
    const val SUMMARY_ID_UNIFIED = UnifiedConversationFoldingPolicy.SUMMARY_ID

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_FRIEND,
                context.getString(R.string.channel_friend),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.channel_friend_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_GROUP,
                context.getString(R.string.channel_group),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.channel_group_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SPECIAL,
                context.getString(R.string.channel_special),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.channel_special_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_QZONE,
                context.getString(R.string.channel_qzone),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_qzone_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BINDING,
                context.getString(R.string.channel_binding),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.channel_binding_desc) }
        )
    }

    fun channelFor(context: Context, conv: Conversation): String = QqChannelPolicy.parentChannelFor(
        type = conv.type,
        isSpecial = conv.isSpecial,
        specialGroupUsesSpecialChannel = Prefs.isSpecialGroupUsesSpecialChannel(context),
    )

    /** Create once. Never recreate or delete so user-locked channel settings survive. */
    fun ensureConversationChannel(context: Context, conv: Conversation): String {
        val parentId = channelFor(context, conv)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !conv.shortcutPushed) return parentId
        val nm = context.getSystemService(NotificationManager::class.java) ?: return parentId
        val shortcutId = ConversationShortcuts.shortcutId(conv)
        val id = ConversationChannelPolicy.channelId(parentId, shortcutId)
        val existing = nm.getNotificationChannel(id)
        if (ConversationChannelPolicy.shouldCreate(existing != null, conv.shortcutPushed)) {
            val parent = nm.getNotificationChannel(parentId) ?: return parentId
            val channel = NotificationChannel(id, conv.title, parent.importance)
            channel.setConversationId(parentId, shortcutId)
            nm.createNotificationChannel(channel)
        } else if (existing != null && ConversationChannelPolicy.shouldUpdateName(
                existing.name?.toString(), conv.title
            )
        ) {
            existing.name = conv.title
            nm.createNotificationChannel(existing)
        }
        return if (nm.getNotificationChannel(id) != null) id else parentId
    }

    fun groupKeyFor(type: ConversationType): String = GROUP_UNIFIED

    private fun smallIcon(context: Context, conv: Conversation?): Icon {
        when (Prefs.iconChoice(context)) {
            Prefs.ICON_QQ -> return Icon.createWithResource(context, R.drawable.ic_stat_qq)
            Prefs.ICON_TIM -> return Icon.createWithResource(context, R.drawable.ic_stat_tim)
            Prefs.ICON_ORIGINAL -> conv?.smallIcon?.let { return it }
            Prefs.ICON_CUSTOM -> CustomNotificationIcon.load(context)?.let { return it }
        }
        // ICON_AUTO (default): match source app / QZone cleanly.
        if (conv != null) {
            if (conv.type == ConversationType.QZONE || conv.type == ConversationType.QZONE_SPECIAL) {
                return Icon.createWithResource(context, R.drawable.ic_stat_qzone)
            }
            return when (conv.sourceApp) {
                QqSourceApp.TIM -> Icon.createWithResource(context, R.drawable.ic_stat_tim)
                QqSourceApp.QQ -> Icon.createWithResource(context, R.drawable.ic_stat_qq)
            }
        }
        return Icon.createWithResource(context, R.drawable.ic_stat_qq)
    }

    private fun messagePerson(context: Context, conv: Conversation, sender: String, avatar: Icon?): Person {
        val circular = Prefs.isCircularAvatarEnabled(context)
        val senderIcon = when (conv.type) {
            ConversationType.GROUP -> {
                AvatarDiskCache.getIcon(context, conv.sourceApp, "sender", sender)?.let { cached ->
                    if (circular) AvatarIconProcessor.circularize(context, cached) ?: cached else cached
                }
            }
            else -> avatar
        }
        val builder = Person.Builder()
            .setName(sender)
            .setKey(ConversationPersonKeys.sender(ConversationShortcuts.shortcutId(conv), sender))
            .setBot(false)
        senderIcon?.let { builder.setIcon(it) }
        return builder.build()
    }

    private fun summaryLaunchIntent(context: Context): PendingIntent? {
        val pm = context.packageManager
        val launch = pm.getLaunchIntentForPackage(QqSourceApp.QQ.packageName)
            ?: pm.getLaunchIntentForPackage(QqSourceApp.TIM.packageName)
            ?: pm.getLaunchIntentForPackage(context.packageName)
            ?: return null
        return PendingIntent.getActivity(
            context,
            0,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun compatPendingIntent(
        context: Context,
        conv: Conversation,
        action: String,
        mutable: Boolean,
    ): PendingIntent {
        val intent = Intent(context, AndroidAutoCompatActionReceiver::class.java).apply {
            this.action = action
            data = Uri.Builder().scheme("qne-aa-compat")
                .authority(context.packageName)
                .appendPath(conv.sourceUserId.toString())
                .appendPath(conv.nid.toString())
                .appendPath(conv.routeToken)
                .appendPath(action.substringAfterLast('.'))
                .build()
            putExtra(AndroidAutoCompatActionReceiver.EXTRA_NID, conv.nid)
            putExtra(AndroidAutoCompatActionReceiver.EXTRA_SOURCE_USER_ID, conv.sourceUserId)
            putExtra(AndroidAutoCompatActionReceiver.EXTRA_ROUTE_TOKEN, conv.routeToken)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) {
            PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    private fun deletePendingIntent(context: Context, conv: Conversation): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            conv.nid,
            Intent(context, EvolutionActionReceiver::class.java).apply {
                action = EvolutionActionReceiver.ACTION_DELETE
                putExtra(EvolutionActionReceiver.EXTRA_NID, conv.nid)
                putExtra(EvolutionActionReceiver.EXTRA_SOURCE_USER_ID, conv.sourceUserId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun buildConversationNotification(
        context: Context,
        conv: Conversation,
        silent: Boolean,
    ): Notification {
        require(CurrentUserScope.accepts(conv)) { "conversation is outside current user" }
        val avatar = conv.displayLargeIcon(Prefs.isCircularAvatarEnabled(context))
        val selfName = context.getString(R.string.self_display_name)
        val style = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Notification.MessagingStyle(
                Person.Builder().setName(selfName).setKey(ConversationPersonKeys.SELF).setBot(false).build()
            )
        } else {
            @Suppress("DEPRECATION")
            Notification.MessagingStyle(selfName)
        }
        for (msg in conv.messages.takeLast(QqUnreadTrimPolicy.MAX_HISTORY_MESSAGES)) {
            if (msg.sender != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                style.addMessage(msg.text, msg.timestamp, messagePerson(context, conv, msg.sender, avatar))
            } else {
                style.addMessage(msg.text, msg.timestamp, msg.sender)
            }
        }
        val metadata = ConversationMetadataPolicy.forConversation(conv.title, conv.type)
        style.conversationTitle = metadata.conversationTitle
        style.isGroupConversation = metadata.isGroupConversation

        val builder = Notification.Builder(context, ensureConversationChannel(context, conv))
            .setSmallIcon(smallIcon(context, conv))
            .setColor(conv.sourceApp.brandColorArgb)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentTitle(conv.title)
            .setContentText(conv.messages.lastOrNull()?.text ?: "")
            .setSubText(conv.sourceApp.displayName)
            .setShowWhen(true)
            .setWhen(conv.messages.lastOrNull()?.timestamp ?: System.currentTimeMillis())
            .setContentIntent(requireNotNull(conv.contentIntent) { "original QQ/TIM contentIntent is required" })
            .setDeleteIntent(deletePendingIntent(context, conv))
            .setAutoCancel(true)
            .setGroup(GROUP_UNIFIED)
            .setStyle(style)
            .setOnlyAlertOnce(silent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            ConversationPublicationPolicy.associateAsConversation(conv.shortcutPushed)
        ) {
            builder.setShortcutId(ConversationShortcuts.shortcutId(conv))
            builder.setLocusId(LocusId(ConversationShortcuts.shortcutId(conv)))
        }

        if (Prefs.isBubbleEnabled(context) &&
            conv.directChatEligible &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            (conv.type == ConversationType.DIRECT || conv.type == ConversationType.GROUP) &&
            ConversationShortcuts.isTargetPublished(context, conv)
        ) {
            builder.setBubbleMetadata(
                Notification.BubbleMetadata.Builder(ConversationShortcuts.shortcutId(conv))
                    .setDesiredHeight(Int.MAX_VALUE)
                    .build()
            )
        }
        avatar?.let { builder.setLargeIcon(it) }
        val unread = AndroidAutoUnreadCountPolicy.count(conv.lastCounter, conv.messages.size)
        builder.setNumber(unread)

        val replyEnabled = Prefs.isReplyEnabled(context)
        val replyIntent = conv.replyPendingIntent
        val replyInputs = conv.replyRemoteInputs
        val plan = AndroidAutoCompatPolicy.plan(
            enabled = Prefs.isAndroidAutoCompatActionsEnabled(context),
            hasRealReply = replyEnabled && replyIntent != null && replyInputs.isNotEmpty(),
            hasRealMarkRead = conv.readPendingIntent != null,
        )
        when (plan.reply) {
            CompatActionKind.REAL -> {
                val actionBuilder = Notification.Action.Builder(
                    conv.replySourceAction?.getIcon()
                        ?: Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_reply),
                    requireNotNull(replyIntent),
                )
                replyInputs.forEach(actionBuilder::addRemoteInput)
                actionBuilder.setAllowGeneratedReplies(
                    conv.replySourceAction?.allowGeneratedReplies ?: true
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                }
                builder.addAction(actionBuilder.build())
            }
            CompatActionKind.SIMULATED -> if (replyEnabled) {
                val remoteInput = android.app.RemoteInput.Builder(
                    AndroidAutoCompatPolicy.REMOTE_INPUT_RESULT_KEY
                ).setLabel(context.getString(R.string.action_reply_simulated)).build()
                val actionBuilder = Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_reply_simulated),
                    compatPendingIntent(
                        context,
                        conv,
                        AndroidAutoCompatActionReceiver.ACTION_SIMULATED_REPLY,
                        mutable = true,
                    ),
                ).addRemoteInput(remoteInput)
                    .setAllowGeneratedReplies(true)
                    .addExtras(Bundle().apply {
                        putBoolean(
                            AndroidAutoCompatPolicy.EXTRA_SHOWS_USER_INTERFACE,
                            AndroidAutoCompatPolicy.REPLY_SHOWS_USER_INTERFACE,
                        )
                    })
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                }
                builder.addAction(actionBuilder.build())
            }
            CompatActionKind.NONE -> Unit
        }

        when (plan.markRead) {
            CompatActionKind.REAL -> {
                val actionBuilder = Notification.Action.Builder(
                    conv.readSourceAction?.getIcon()
                        ?: Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_mark_read),
                    requireNotNull(conv.readPendingIntent),
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
                }
                builder.addAction(actionBuilder.build())
            }
            CompatActionKind.SIMULATED -> {
                val actionBuilder = Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_mark_read_simulated),
                    compatPendingIntent(
                        context,
                        conv,
                        AndroidAutoCompatActionReceiver.ACTION_SIMULATED_MARK_READ,
                        mutable = false,
                    ),
                ).addExtras(Bundle().apply {
                    putBoolean(
                        AndroidAutoCompatPolicy.EXTRA_SHOWS_USER_INTERFACE,
                        AndroidAutoCompatPolicy.MARK_READ_SHOWS_USER_INTERFACE,
                    )
                })
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
                }
                builder.addAction(actionBuilder.build())
            }
            CompatActionKind.NONE -> Unit
        }

        return builder.build().also { notification ->
            notification.extras.putInt("android.conversationUnreadMessageCount", unread)
            val compatStyle = NotificationCompat.MessagingStyle(
                CompatPerson.Builder()
                    .setName(selfName)
                    .setKey(ConversationPersonKeys.SELF)
                    .setBot(false)
                    .build()
            ).setConversationTitle(metadata.conversationTitle)
                .setGroupConversation(metadata.isGroupConversation)
            conv.messages.takeLast(QqUnreadTrimPolicy.MAX_HISTORY_MESSAGES).forEach { message ->
                val sender = message.sender?.let { name ->
                    CompatPerson.Builder()
                        .setName(name)
                        .setKey(ConversationPersonKeys.sender(ConversationShortcuts.shortcutId(conv), name))
                        .setBot(false)
                        .build()
                }
                compatStyle.addMessage(message.text, message.timestamp, sender)
            }
            compatStyle.addCompatExtras(notification.extras)
        }
    }

    sealed class SummarySyncPlan {
        data class Post(val notification: Notification) : SummarySyncPlan()
        data object Cancel : SummarySyncPlan()
        data object NoChange : SummarySyncPlan()
    }

    private fun summaryChannelId(context: Context): String {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return CHANNEL_FRIEND
        val preferred = nm.getNotificationChannel(CHANNEL_FRIEND)
        if (preferred != null && preferred.importance != NotificationManager.IMPORTANCE_NONE) {
            return CHANNEL_FRIEND
        }
        return QqChannelPolicy.ALL_PARENT_CHANNELS.firstOrNull { id ->
            val ch = nm.getNotificationChannel(id)
            ch != null && ch.importance != NotificationManager.IMPORTANCE_NONE
        } ?: CHANNEL_FRIEND
    }

    fun planSummarySync(
        context: Context,
        excludeIds: Set<Int> = emptySet(),
        freshlyPostedIds: Set<Int> = emptySet(),
        onlyIfChanged: Boolean = false,
    ): SummarySyncPlan {
        val nm = context.getSystemService(NotificationManager::class.java)
        val activeShade = runCatching { nm?.activeNotifications?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .mapNotNull { sbn ->
                val n = sbn.notification ?: return@mapNotNull null
                val isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
                val isBubbleSuppressed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    (n.flags and Notification.FLAG_BUBBLE) != 0 &&
                    n.bubbleMetadata?.isNotificationSuppressed == true
                val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = n.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                UnifiedConversationFoldingPolicy.ActiveShadeEntry(
                    id = sbn.id,
                    groupKey = n.group,
                    isGroupSummary = isGroupSummary,
                    isBubbleSuppressed = isBubbleSuppressed,
                    title = title,
                    lastMessage = text,
                    postTime = n.`when`.takeIf { it > 0L } ?: sbn.postTime,
                )
            }
        val merged = UnifiedConversationFoldingPolicy.mergeWithActiveShade(
            conversations = ConversationStore.allForUser(CurrentUserScope.id()),
            activeShade = activeShade,
            ignoredIds = QqListenerService.nonConversationNotificationIds() + excludeIds,
            freshlyPostedIds = freshlyPostedIds,
        )
        val policy = UnifiedConversationFoldingPolicy.evaluate(merged)
        val summaryText = "${policy.totalCount} 个会话有新消息"
        if (onlyIfChanged && !UnifiedConversationFoldingPolicy.shouldUpdateSummary(
                activeShade = activeShade,
                result = policy,
                summaryText = summaryText,
                summaryId = SUMMARY_ID_UNIFIED,
            )
        ) {
            return SummarySyncPlan.NoChange
        }
        if (!policy.showSummary) return SummarySyncPlan.Cancel
        val latestTimestamp = policy.entries.firstOrNull()?.lastTimestamp ?: System.currentTimeMillis()
        val style = Notification.InboxStyle().setBigContentTitle("QQ通知进化")
        policy.entries.forEach { entry ->
            style.addLine("${entry.title}：${entry.lastMessage}")
        }
        style.setSummaryText(summaryText)
        val notification = Notification.Builder(context, summaryChannelId(context))
            .setSmallIcon(smallIcon(context, null))
            .setColor(QqSourceApp.QQ.brandColorArgb)
            .setContentTitle("QQ通知进化")
            .setContentText(summaryText)
            .setShowWhen(true)
            .setWhen(latestTimestamp)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setGroup(GROUP_UNIFIED)
            .setGroupSummary(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setContentIntent(summaryLaunchIntent(context))
            .setAutoCancel(true)
            .setStyle(style)
            .setOnlyAlertOnce(true)
            .build()
        return SummarySyncPlan.Post(notification)
    }

    fun buildSummaryNotification(
        context: Context,
        excludeIds: Set<Int> = emptySet(),
        freshlyPostedIds: Set<Int> = emptySet(),
    ): Notification? = when (val plan = planSummarySync(context, excludeIds, freshlyPostedIds)) {
        is SummarySyncPlan.Post -> plan.notification
        SummarySyncPlan.Cancel, SummarySyncPlan.NoChange -> null
    }
}
