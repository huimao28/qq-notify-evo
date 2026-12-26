/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Standalone notification listener for QQ (com.tencent.mobileqq) and TIM (com.tencent.tim).
 *
 * Flow: QQ/TIM posts -> onNotificationPosted -> parse multi-format payload -> resolve
 * deterministic per-conversation ID + avatar cache -> cancel original -> publish stable
 * conversation shortcut + MessagingStyle notification under 5 channels -> record optional
 * encrypted history -> maintain unified folding summary -> optional rate-limited bubble learning.
 */
class QqListenerService : NotificationListenerService() {
    private val ownRemovals = linkedSetOf<Triple<Int, String, Long>>()
    private var androidAutoLiveData: LiveData<Int>? = null
    private var androidAutoLastApplied: Boolean? = null

    private val androidAutoObserver = Observer<Int> { rawType ->
        val type = AndroidAutoConnectionMonitor.mapConnectionType(rawType)
        AndroidAutoConnectionStateStore.update(type)
        if (Prefs.androidAutoCompatMode(this) != Prefs.ANDROID_AUTO_MODE_AUTO) return@Observer
        val enabled = AndroidAutoCompatAutoPolicy.simulatedActionsEnabled(type) ?: return@Observer
        if (androidAutoLastApplied == enabled &&
            Prefs.isAndroidAutoCompatActionsEnabled(this) == enabled
        ) return@Observer
        androidAutoLastApplied = enabled
        if (Prefs.isAndroidAutoCompatActionsEnabled(this) != enabled) {
            Prefs.setAndroidAutoCompatAutoEffective(this, enabled)
            Log.i(TAG, "Android Auto auto-toggle simulated actions enabled=$enabled rawType=$rawType")
        }
    }

    private fun replaceOriginal(sbn: StatusBarNotification) {
        val marker = Triple(sbn.userId, sbn.key, sbn.postTime)
        ownRemovals.add(marker)
        if (ownRemovals.size > 128) ownRemovals.remove(ownRemovals.first())
        try {
            cancelNotification(sbn.key)
        } catch (e: RuntimeException) {
            ownRemovals.remove(marker)
            throw e
        }
    }

    private fun sourceUserForProcessing(sbn: StatusBarNotification): Int? {
        val sourceUserId = sbn.userId
        val currentUserId = CurrentUserScope.id()
        if (UserIsolationPolicy.decide(sourceUserId, currentUserId, null) ==
            UserIsolationDecision.IGNORE_SOURCE_USER
        ) {
            Log.i(TAG, "Ignored QQ/TIM notification: sourceUserId=$sourceUserId currentUserId=$currentUserId")
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.FOREIGN_USER)
            return null
        }
        return UserIsolationPolicy.normalizeSourceUserId(sourceUserId, currentUserId)
    }

    private fun captureBridgeActions(notification: Notification, conv: Conversation) {
        val actions = notification.actions?.toList().orEmpty()
        val standard = actions.mapIndexed { index, action ->
            val inputs = action.remoteInputs?.toList().orEmpty()
            ActionCandidate(
                index = index,
                hasPendingIntent = action.actionIntent != null,
                remoteInputResultKeys = inputs.map { it.resultKey },
                allowsFreeFormInput = inputs.any { it.allowFreeFormInput },
                semanticAction = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    action.semanticAction
                } else 0,
            )
        }
        val car = Notification.CarExtender(notification).unreadConversation
        val carRemoteInput = car?.remoteInput
        val selection = AndroidAutoActionPolicy.select(
            standard = standard,
            carReply = carRemoteInput?.let {
                ActionCandidate(-1, car.replyPendingIntent != null, listOf(it.resultKey), it.allowFreeFormInput)
            },
            carRead = car?.let { ActionCandidate(-2, it.readPendingIntent != null) },
        )

        conv.replyPendingIntent = null
        conv.replyRemoteInputs = emptyList()
        conv.replySourceAction = null
        conv.readPendingIntent = null
        conv.readSourceAction = null

        selection.reply?.let { selected ->
            if (selected.source == ActionBridgeSource.STANDARD) {
                val source = actions[selected.index]
                conv.replyPendingIntent = source.actionIntent
                conv.replyRemoteInputs = source.remoteInputs?.toList().orEmpty()
                conv.replySourceAction = source
            } else {
                conv.replyPendingIntent = car?.replyPendingIntent
                conv.replyRemoteInputs = listOfNotNull(carRemoteInput)
            }
        }
        selection.markRead?.let { selected ->
            if (selected.source == ActionBridgeSource.STANDARD) {
                val source = actions[selected.index]
                conv.readPendingIntent = source.actionIntent
                conv.readSourceAction = source
            } else {
                conv.readPendingIntent = car?.readPendingIntent
            }
        }
    }

    companion object {
        private const val TAG = "QNE.Listener"
        private val listenerConnected = AtomicBoolean(false)
        private val bubbleExclusivity = BubbleExclusivityTracker()
        private val NON_CONVERSATION_NOTIFICATION_IDS: Set<Int> = buildSet {
            add(NotificationFactory.SUMMARY_ID_UNIFIED)
            UnifiedConversationFoldingPolicy.LEGACY_SUMMARY_IDS.forEach(::add)
            add(OptionalKeepAliveService.NOTIFICATION_ID)
        }

        internal fun nonConversationNotificationIds(): Set<Int> = NON_CONVERSATION_NOTIFICATION_IDS

        fun isListenerConnected(): Boolean = listenerConnected.get()

        private fun notificationManager(context: Context): NotificationManager? =
            context.getSystemService(NotificationManager::class.java)

        /** Records a trampoline bubble launch and closes other already-opened bubbles. */
        fun onBubbleLaunched(context: Context, keepNid: Int): Int {
            bubbleExclusivity.onBubbleLaunched(keepNid)
            return closeOtherBubbles(context, keepNid, onlyOpened = true)
        }

        /**
         * Closes other active bubbles created by this app via NotificationManager.cancel,
         * without demoting notifications or removing conversation shortcuts/channels.
         */
        fun closeOtherBubbles(context: Context, keepNid: Int, onlyOpened: Boolean): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0
            val nm = notificationManager(context) ?: return 0
            val currentUserId = CurrentUserScope.id()
            val active = runCatching { nm.activeNotifications?.toList().orEmpty() }
                .getOrDefault(emptyList())
            val previouslyOpened = if (onlyOpened) bubbleExclusivity.openedIdsSnapshot() else emptySet()
            val targets = BubbleExclusivityPolicy.otherBubbleIdsToClose(
                active = active.map { sbn ->
                    val n = sbn.notification
                    val isBubble = n != null && (n.flags and Notification.FLAG_BUBBLE) != 0
                    val meta = n?.bubbleMetadata
                    val isOpened = isBubble && meta != null &&
                        (meta.isNotificationSuppressed || meta.autoExpandBubble)
                    ActiveOwnNotification(
                        id = sbn.id,
                        isBubble = isBubble,
                        isOpened = isOpened,
                    )
                },
                keepNid = keepNid,
                ignoredIds = NON_CONVERSATION_NOTIFICATION_IDS,
                onlyOpened = onlyOpened,
                previouslyOpenedIds = previouslyOpened,
            )
            val closedIds = LinkedHashSet<Int>()
            for (targetId in targets) {
                val matching = active.firstOrNull { it.id == targetId }
                if (matching != null) {
                    nm.cancel(matching.tag, targetId)
                } else {
                    nm.cancel(targetId)
                }
                ConversationStore.remove(targetId, currentUserId)
                bubbleExclusivity.onNotificationRemoved(targetId)
                closedIds.add(targetId)
            }
            if (closedIds.isNotEmpty()) {
                refreshSummaries(context, excludeIds = closedIds)
            }
            return closedIds.size
        }

        fun repostConversation(context: Context, conv: Conversation, silent: Boolean) {
            if (!CurrentUserScope.accepts(conv)) return
            val nm = notificationManager(context) ?: return
            ConversationShortcuts.publish(context, conv)
            bubbleExclusivity.noteConversationPosted(conv.nid, SystemClock.elapsedRealtime())
            nm.notify(
                conv.nid,
                NotificationFactory.buildConversationNotification(context, conv, silent),
            )
            refreshSummaries(context, freshlyPostedIds = setOf(conv.nid))
        }

        fun cancelEvolved(context: Context, nid: Int, sourceUserId: Int) {
            if (sourceUserId != CurrentUserScope.id()) return
            val nm = notificationManager(context) ?: return
            nm.cancel(nid)
            bubbleExclusivity.onNotificationRemoved(nid)
            ConversationShortcuts.remove(context, nid, sourceUserId)
            refreshSummaries(context, excludeIds = setOf(nid))
        }

        fun refreshSummaries(
            context: Context,
            excludeIds: Set<Int> = emptySet(),
            freshlyPostedIds: Set<Int> = emptySet(),
            onlyIfChanged: Boolean = false,
        ) {
            val nm = notificationManager(context) ?: return
            when (
                val plan = NotificationFactory.planSummarySync(
                    context = context,
                    excludeIds = excludeIds,
                    freshlyPostedIds = freshlyPostedIds,
                    onlyIfChanged = onlyIfChanged,
                )
            ) {
                is NotificationFactory.SummarySyncPlan.Post ->
                    nm.notify(NotificationFactory.SUMMARY_ID_UNIFIED, plan.notification)
                NotificationFactory.SummarySyncPlan.Cancel ->
                    nm.cancel(NotificationFactory.SUMMARY_ID_UNIFIED)
                NotificationFactory.SummarySyncPlan.NoChange -> Unit
            }
        }

        fun reconcileNotifications(context: Context) {
            val nm = notificationManager(context) ?: return
            UnifiedConversationFoldingPolicy.LEGACY_SUMMARY_IDS.forEach(nm::cancel)
            ConversationStore.allForUser(CurrentUserScope.id()).forEach { conv ->
                nm.notify(conv.nid, NotificationFactory.buildConversationNotification(context, conv, true))
            }
            refreshSummaries(context)
        }

        fun cancelForSourceApp(context: Context, sourceApp: QqSourceApp) {
            val nm = notificationManager(context) ?: return
            val currentUserId = CurrentUserScope.id()
            val removed = ConversationStore.removeBySourceApp(currentUserId, sourceApp)
            removed.forEach {
                nm.cancel(it.nid)
                bubbleExclusivity.onNotificationRemoved(it.nid)
            }
            refreshSummaries(context, excludeIds = removed.map { it.nid }.toSet())
        }

        fun cancelAll(context: Context) {
            val nm = notificationManager(context) ?: return
            val currentUserId = CurrentUserScope.id()
            val allConvs = ConversationStore.all()
            allConvs.filter { it.sourceUserId == currentUserId }.forEach { nm.cancel(it.nid) }
            runCatching { nm.activeNotifications?.toList().orEmpty() }
                .getOrDefault(emptyList())
                .filter { sbn ->
                    sbn.id !in NON_CONVERSATION_NOTIFICATION_IDS &&
                        sbn.notification?.group == NotificationFactory.GROUP_UNIFIED
                }
                .forEach { sbn ->
                    if (sbn.tag != null) nm.cancel(sbn.tag, sbn.id) else nm.cancel(sbn.id)
                }
            bubbleExclusivity.clear()
            ConversationShortcuts.removeAll(context, allConvs)
            nm.cancel(NotificationFactory.SUMMARY_ID_UNIFIED)
            UnifiedConversationFoldingPolicy.LEGACY_SUMMARY_IDS.forEach(nm::cancel)
            ConversationStore.clear()
        }
    }

    override fun onListenerConnected() {
        listenerConnected.set(true)
        NotificationFactory.ensureChannels(this)
        val staleUsers = ConversationStore.removeOtherUsers(CurrentUserScope.id())
        ConversationShortcuts.removeAll(this, staleUsers)
        ConversationShortcuts.pruneOrphans(this)
        reconcileNotifications(this)
        seedOwnBubbleStates()
        startAndroidAutoMonitoring()
        KeepAliveCoordinator.restoreIfEnabled(this)
    }

    private fun seedOwnBubbleStates() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val nm = notificationManager(this) ?: return
        val active = runCatching { nm.activeNotifications?.toList().orEmpty() }
            .getOrDefault(emptyList())
        val snapshots = active
            .filter { it.id !in NON_CONVERSATION_NOTIFICATION_IDS }
            .mapNotNull { sbn ->
                val n = sbn.notification ?: return@mapNotNull null
                val isBubble = (n.flags and Notification.FLAG_BUBBLE) != 0
                val meta = n.bubbleMetadata
                val isOpened = isBubble && meta != null &&
                    (meta.isNotificationSuppressed || meta.autoExpandBubble)
                ActiveOwnBubbleSnapshot(
                    id = sbn.id,
                    isBubble = isBubble,
                    isOpened = isOpened,
                )
            }
        bubbleExclusivity.seedFromActive(snapshots)
    }

    private fun handleOwnNotificationPosted(sbn: StatusBarNotification) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (sourceUserForProcessing(sbn) == null) return
        if (sbn.id in NON_CONVERSATION_NOTIFICATION_IDS) return
        val n = sbn.notification ?: return
        val isBubble = (n.flags and Notification.FLAG_BUBBLE) != 0
        val meta = n.bubbleMetadata
        val trigger = bubbleExclusivity.onOwnNotificationPosted(
            nid = sbn.id,
            isBubble = isBubble,
            isSuppressed = isBubble && meta?.isNotificationSuppressed == true,
            isAutoExpand = isBubble && meta?.autoExpandBubble == true,
            nowMillis = SystemClock.elapsedRealtime(),
        )
        when (trigger) {
            BubbleOpenTrigger.NONE -> refreshSummaries(this, onlyIfChanged = true)
            BubbleOpenTrigger.FROM_SHADE -> {
                val closed = closeOtherBubbles(this, keepNid = sbn.id, onlyOpened = false)
                if (closed > 0) {
                    Log.i(TAG, "Closed $closed other active bubble(s) on shade open for keepNid=${sbn.id}")
                } else {
                    refreshSummaries(this)
                }
            }
            BubbleOpenTrigger.FROM_STACK -> {
                val closed = closeOtherBubbles(this, keepNid = sbn.id, onlyOpened = true)
                if (closed > 0) {
                    Log.i(TAG, "Closed $closed other opened bubble(s) on stack open for keepNid=${sbn.id}")
                } else {
                    refreshSummaries(this)
                }
            }
        }
    }

    private fun startAndroidAutoMonitoring() {
        stopAndroidAutoMonitoring()
        runCatching {
            CarConnection(applicationContext).type.also { liveData ->
                androidAutoLiveData = liveData
                liveData.observeForever(androidAutoObserver)
            }
        }.onFailure {
            androidAutoLiveData = null
            AndroidAutoConnectionStateStore.update(AndroidAutoConnectionType.UNKNOWN)
            Log.w(TAG, "Android Auto monitoring unavailable: ${it.javaClass.simpleName}")
        }
    }

    private fun stopAndroidAutoMonitoring() {
        androidAutoLiveData?.removeObserver(androidAutoObserver)
        androidAutoLiveData = null
        androidAutoLastApplied = null
    }

    override fun onListenerDisconnected() {
        stopAndroidAutoMonitoring()
        listenerConnected.set(false)
        ownRemovals.clear()
        bubbleExclusivity.clear()
        ManualConversationLearning.cancelPending()
        cancelAll(this)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        stopAndroidAutoMonitoring()
        listenerConnected.set(false)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) {
            handleOwnNotificationPosted(sbn)
            return
        }
        val sourceApp = QqSourceApp.fromPackage(sbn.packageName) ?: return
        InMemoryDiagnostics.record(sbn.userId, DiagnosticStage.RECEIVED)
        val sourceUserId = sourceUserForProcessing(sbn) ?: return
        val n = sbn.notification ?: return

        if (!Prefs.isEnabled(this) || !Prefs.isSourceEnabled(this, sourceApp)) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.DISABLED)
            return
        }
        if (n.contentIntent == null) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.MISSING_CONTENT_INTENT)
            return
        }
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.ONGOING)
            return
        }
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.SUMMARY)
            replaceOriginal(sbn)
            return
        }

        val extras = n.extras
        val rawTitle = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val rawText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val rawTicker = n.tickerText?.toString()
        if (rawTitle.isNullOrEmpty()) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.MISSING_TITLE)
            return
        }
        if (rawText.isNullOrEmpty()) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.MISSING_TEXT)
            return
        }

        val parsed = QqNotificationParser.parse(sourceApp, rawTitle, rawText, rawTicker)
        if (parsed == null) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.UNRECOGNIZED)
            return
        }
        if (parsed is ParsedQqNotification.HiddenMessage) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.HIDDEN_MESSAGE)
            return
        }
        if (parsed is ParsedQqNotification.GroupMessage && !Prefs.isGroupEnabled(this)) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.GROUP_DISABLED)
            return
        }
        if ((parsed is ParsedQqNotification.QZoneMessage || parsed is ParsedQqNotification.QZoneSpecialPost) &&
            !Prefs.isQZoneEnabled(this)
        ) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.QZONE_DISABLED)
            return
        }

        val resolved = mapParsed(parsed)
        val nid = QqNotificationIdPolicy.notificationId(sourceApp, resolved.type, resolved.conversationKey)
        val conv = ConversationStore.getOrCreate(
            nid = nid,
            title = resolved.displayTitle,
            sourceUserId = sbn.userId,
            sourceApp = sourceApp,
            conversationKey = resolved.conversationKey,
            currentUserId = sourceUserId,
        )
        val effectiveType = QqNotificationIdPolicy.mergeConversationType(conv.type, resolved.type)
        conv.type = effectiveType
        conv.isSpecial = resolved.isSpecial
        conv.title = resolved.displayTitle
        conv.replaceSnapshot(sbn.key, sbn.postTime, n.contentIntent, n.shortcutId)
        conv.directChatEligible = Prefs.isDirectChatEnabled(this) &&
            (effectiveType == ConversationType.DIRECT || effectiveType == ConversationType.GROUP)
        InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.BUBBLE_ELIGIBILITY)

        val identityResolution = ConversationIdentityStore.resolve(
            context = this,
            nid = conv.nid,
            sourceUserId = conv.sourceUserId,
            sourceApp = sourceApp,
            type = effectiveType,
            conversationKey = resolved.conversationKey,
            sourceIdentity = conv.sourceIdentity,
        )
        conv.conversationStableId = identityResolution.id
        conv.conversationIdentityKind = identityResolution.kind
        conv.smallIcon = n.smallIcon

        val circular = Prefs.isCircularAvatarEnabled(this)
        val avatarScope = QqNotificationIdPolicy.identityScope(effectiveType)
        val rawLargeIcon = n.getLargeIcon()
        if (rawLargeIcon != null && !resolved.mergedMultiContact) {
            AvatarDiskCache.putIcon(this, sourceApp, avatarScope, resolved.conversationKey, rawLargeIcon)
            if (effectiveType == ConversationType.DIRECT) {
                AvatarDiskCache.putIcon(this, sourceApp, "sender", resolved.senderName, rawLargeIcon)
            }
            conv.updateLargeIcon(this, rawLargeIcon, circular)
        } else {
            val cached = AvatarDiskCache.getIcon(this, sourceApp, avatarScope, resolved.conversationKey)
            if (cached != null) {
                conv.updateLargeIcon(this, cached, circular)
            } else if (rawLargeIcon != null && conv.originalLargeIcon == null) {
                conv.updateLargeIcon(this, rawLargeIcon, circular)
            }
        }

        conv.contentIntent = n.contentIntent
        captureBridgeActions(n, conv)

        val last = conv.messages.lastOrNull()
        val duplicate = last != null &&
            last.text == resolved.messageBody &&
            last.sender == resolved.senderName &&
            (!resolved.explicitCount || resolved.unreadCount == conv.lastCounter)
        if (!duplicate) {
            conv.messages.add(ChatMessage(resolved.messageBody, resolved.senderName, sbn.postTime))
            if (resolved.explicitCount) conv.lastCounter = resolved.unreadCount
        }
        QqUnreadTrimPolicy.trimInPlace(
            messages = conv.messages,
            reportedUnreadCount = resolved.unreadCount,
            explicitCount = resolved.explicitCount,
        )

        replaceOriginal(sbn)
        val nm = notificationManager(this) ?: return
        ConversationShortcuts.publish(this, conv)
        if (!conv.shortcutPushed) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.SHORTCUT_FAILED)
        }
        bubbleExclusivity.noteConversationPosted(conv.nid, SystemClock.elapsedRealtime())
        nm.notify(
            conv.nid,
            NotificationFactory.buildConversationNotification(this, conv, silent = false),
        )
        InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.EVOLVED_POSTED)
        HistoryRecorder.recordEvolved(this, conv)
        AppTelemetry.trackNotificationProcessed(this)
        refreshSummaries(this, freshlyPostedIds = setOf(conv.nid))
        ManualConversationLearning.considerAutomatic(this, conv)
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int,
    ) {
        if (sbn == null) return
        if (sbn.packageName == packageName) {
            val userId = sourceUserForProcessing(sbn)
            if (userId != null) {
                bubbleExclusivity.onNotificationRemoved(sbn.id)
                if (sbn.id !in NON_CONVERSATION_NOTIFICATION_IDS) {
                    ConversationStore.remove(sbn.id, userId)
                    refreshSummaries(this, excludeIds = setOf(sbn.id))
                }
            }
            return
        }
        val sourceApp = QqSourceApp.fromPackage(sbn.packageName) ?: return
        val sourceUserId = sourceUserForProcessing(sbn) ?: return
        val own = ownRemovals.remove(Triple(sbn.userId, sbn.key, sbn.postTime))
        if (own && reason == REASON_LISTENER_CANCEL) return

        val removed = if (reason == REASON_APP_CANCEL_ALL) {
            ConversationStore.removeBySourceApp(sourceUserId, sourceApp)
        } else {
            ConversationStore.removeByNotificationKey(sourceUserId, sbn.key)
        }
        if (removed.isEmpty()) return
        val nm = notificationManager(this) ?: return
        removed.forEach { conv ->
            ConversationShortcuts.remove(this, conv.nid, sourceUserId)
            nm.cancel(conv.nid)
            bubbleExclusivity.onNotificationRemoved(conv.nid)
        }
        refreshSummaries(this, excludeIds = removed.map { it.nid }.toSet())
    }

    private data class ResolvedPayload(
        val type: ConversationType,
        val conversationKey: String,
        val displayTitle: String,
        val senderName: String,
        val messageBody: String,
        val isSpecial: Boolean,
        val unreadCount: Int,
        val explicitCount: Boolean,
        val mergedMultiContact: Boolean,
    )

    private fun mapParsed(parsed: ParsedQqNotification): ResolvedPayload = when (parsed) {
        is ParsedQqNotification.PrivateMessage -> ResolvedPayload(
            type = ConversationType.DIRECT,
            conversationKey = parsed.sender,
            displayTitle = parsed.sender,
            senderName = parsed.sender,
            messageBody = parsed.message,
            isSpecial = parsed.special,
            unreadCount = parsed.unreadCount,
            explicitCount = parsed.explicitCount,
            mergedMultiContact = parsed.mergedMultiContact,
        )
        is ParsedQqNotification.GroupMessage -> ResolvedPayload(
            type = ConversationType.GROUP,
            conversationKey = parsed.groupName,
            displayTitle = parsed.groupName,
            senderName = parsed.sender,
            messageBody = parsed.message,
            isSpecial = parsed.special,
            unreadCount = parsed.unreadCount,
            explicitCount = parsed.explicitCount,
            mergedMultiContact = parsed.mergedMultiContact,
        )
        is ParsedQqNotification.QZoneMessage -> {
            val title = getString(R.string.notify_qzone_title)
            ResolvedPayload(
                type = ConversationType.QZONE,
                conversationKey = "qzone",
                displayTitle = title,
                senderName = title,
                messageBody = parsed.content,
                isSpecial = false,
                unreadCount = parsed.unreadCount,
                explicitCount = parsed.explicitCount,
                mergedMultiContact = false,
            )
        }
        is ParsedQqNotification.QZoneSpecialPost -> {
            val title = getString(R.string.notify_qzone_special_title)
            ResolvedPayload(
                type = ConversationType.QZONE_SPECIAL,
                conversationKey = "qzone_special",
                displayTitle = title,
                senderName = title,
                messageBody = parsed.content,
                isSpecial = true,
                unreadCount = 1,
                explicitCount = false,
                mergedMultiContact = false,
            )
        }
        is ParsedQqNotification.BindingAccountMessage -> ResolvedPayload(
            type = ConversationType.BINDING,
            conversationKey = "binding:${parsed.sender}",
            displayTitle = getString(R.string.notify_binding_title, parsed.sender),
            senderName = parsed.sender,
            messageBody = parsed.message,
            isSpecial = false,
            unreadCount = parsed.unreadCount,
            explicitCount = parsed.explicitCount,
            mergedMultiContact = false,
        )
        is ParsedQqNotification.HiddenMessage -> error("HiddenMessage must be filtered before mapping")
    }
}
