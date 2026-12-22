/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimao.qqnotifyevo

import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log

/** Publishes stable long-lived Android conversation shortcuts for QQ/TIM conversations. */
object ConversationShortcuts {
    private const val TAG = "QNE.Shortcuts"
    private const val MATCH_OWN_SHORTCUTS = ShortcutManager.FLAG_MATCH_DYNAMIC or
        ShortcutManager.FLAG_MATCH_CACHED or ShortcutManager.FLAG_MATCH_PINNED

    fun shortcutId(conv: Conversation): String = conv.conversationStableId.ifEmpty {
        "conv_pending_${conv.sourceUserId}_${conv.nid}"
    }

    internal fun launcherComponent(sourceApp: QqSourceApp) =
        ComponentName(sourceApp.packageName, sourceApp.launcherClass)

    internal fun activityIsUsable(context: Context, component: ComponentName): Boolean {
        val info = try {
            context.packageManager.getActivityInfo(component, 0)
        } catch (_: Exception) {
            null
        } ?: return false
        return ShortcutTargetCore.LauncherAccess(
            exported = info.exported,
            activityEnabled = info.enabled,
            applicationEnabled = info.applicationInfo.enabled,
            permission = info.permission,
        ).usable
    }

    internal fun launcherIsUsable(context: Context, sourceApp: QqSourceApp): Boolean =
        activityIsUsable(context, launcherComponent(sourceApp))

    internal fun resolvedComponent(context: Context, route: LearnedQqRoute): ComponentName? {
        val preferred = route.targetClass?.let { ComponentName(route.sourceApp.packageName, it) }
        if (preferred != null && activityIsUsable(context, preferred)) return preferred
        val fallback = launcherComponent(route.sourceApp)
        return fallback.takeIf { activityIsUsable(context, it) }
    }

    /** Safely reads only primitive extras from a Bundle without crashing on foreign Parcelables. */
    internal fun extractPrimitiveExtras(bundle: Bundle?): Map<String, Any> {
        if (bundle == null) return emptyMap()
        val keys = try {
            bundle.keySet()?.toList().orEmpty()
        } catch (_: RuntimeException) {
            return emptyMap()
        }
        val raw = linkedMapOf<String, Any?>()
        for (key in keys) {
            val value = try {
                @Suppress("DEPRECATION")
                bundle.get(key)
            } catch (_: RuntimeException) {
                null
            }
            if (value != null) raw[key] = value
        }
        return ShortcutTargetCore.filterPersistableExtras(raw)
    }

    /** Restores only from entries owned and returned by this app's ShortcutManager. */
    private fun restoreLearnedRoute(sm: ShortcutManager, conv: Conversation) {
        if (conv.learnedRoute != null || conv.conversationStableId.isBlank()) return
        val own = try {
            sm.getShortcuts(MATCH_OWN_SHORTCUTS)
        } catch (_: RuntimeException) {
            return
        }
        val records = own.map { shortcut ->
            val intent = shortcut.intent
            ShortcutTargetCore.OwnShortcut(
                id = shortcut.id,
                componentPackage = intent?.component?.packageName,
                componentClass = intent?.component?.className,
                action = intent?.action,
                dataUri = intent?.dataString,
                extras = extractPrimitiveExtras(intent?.extras),
            )
        }
        ShortcutTargetCore.restorableRoute(shortcutId(conv), conv.sourceApp, records)?.let { restored ->
            conv.learnedRoute = restored
            conv.autoLearningConsidered = true
            conv.learningStatus = "已从本机系统 Shortcut 恢复直达会话"
        }
    }

    private fun targetIntent(context: Context, conv: Conversation, sm: ShortcutManager? = null): Intent? {
        if (!CurrentUserScope.accepts(conv) || conv.contentIntent == null) return null
        val directEnabled = Prefs.isLauncherControlEnabled(context) && Prefs.isDirectChatEnabled(context)
        if (directEnabled) sm?.let { restoreLearnedRoute(it, conv) }
        val learned = conv.learnedRoute
        val targetComponent = learned?.let { resolvedComponent(context, it) }
        return if (ShortcutTargetCore.kind(
                learned,
                directEnabled,
                targetComponent != null,
            ) == ShortcutTargetCore.Kind.DIRECT
        ) {
            directIntent(requireNotNull(learned), requireNotNull(targetComponent))
        } else {
            trampolineIntent(context, conv)
        }
    }

    internal fun directIntent(context: Context, route: LearnedQqRoute): Intent? {
        val component = resolvedComponent(context, route) ?: return null
        return directIntent(route, component)
    }

    private fun directIntent(route: LearnedQqRoute, component: ComponentName): Intent {
        val action = route.action?.takeIf { it.isNotBlank() } ?: Intent.ACTION_MAIN
        return Intent(action).apply {
            setComponent(component)
            if (action == Intent.ACTION_MAIN) {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            route.dataUri?.takeIf { it.isNotBlank() }?.let { data = Uri.parse(it) }
            for ((key, value) in route.extras) {
                when (value) {
                    is String -> putExtra(key, value)
                    is Int -> putExtra(key, value)
                    is Long -> putExtra(key, value)
                    is Boolean -> putExtra(key, value)
                    is Double -> putExtra(key, value)
                    is Float -> putExtra(key, value)
                }
            }
            if (!hasExtra(ShortcutTargetCore.EXTRA_UIN) && route.uin.isNotEmpty()) {
                putExtra(ShortcutTargetCore.EXTRA_UIN, route.uin)
            }
            if (!hasExtra(ShortcutTargetCore.EXTRA_UIN_TYPE) && route.uinType != null) {
                putExtra(ShortcutTargetCore.EXTRA_UIN_TYPE, route.uinType)
            }
            if (!hasExtra(ShortcutTargetCore.EXTRA_PEER_ID) && !route.peerId.isNullOrEmpty()) {
                putExtra(ShortcutTargetCore.EXTRA_PEER_ID, route.peerId)
            }
            if (!hasExtra(ShortcutTargetCore.EXTRA_OPEN_CHAT_FRAGMENT) && route.uin.isNotEmpty()) {
                putExtra(ShortcutTargetCore.EXTRA_OPEN_CHAT_FRAGMENT, true)
            }
            putExtra(ShortcutTargetCore.EXTRA_ROUTE_VERSION, ShortcutTargetCore.ROUTE_VERSION)
        }
    }

    private fun targetOf(intent: Intent?): ShortcutTargetCore.Target? = intent?.let {
        ShortcutTargetCore.Target(
            componentPackage = it.component?.packageName ?: return null,
            componentClass = it.component?.className ?: return null,
            action = it.action.orEmpty(),
            dataUri = it.dataString,
            categories = it.categories ?: emptySet(),
            extras = extractPrimitiveExtras(it.extras),
        )
    }

    private fun sameTarget(actual: Intent?, expected: Intent): Boolean =
        ShortcutTargetCore.sameTarget(targetOf(actual), requireNotNull(targetOf(expected)))

    fun isTargetPublished(context: Context, conv: Conversation): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val sm = context.getSystemService(ShortcutManager::class.java) ?: return false
            val target = targetIntent(context, conv, sm) ?: return false
            sm.getShortcuts(MATCH_OWN_SHORTCUTS)
                .any { it.id == shortcutId(conv) && sameTarget(it.intent, target) }
        } catch (_: RuntimeException) {
            false
        }
    }

    fun publish(context: Context, conv: Conversation): Boolean {
        if (!CurrentUserScope.accepts(conv) || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val sm = context.getSystemService(ShortcutManager::class.java) ?: return false
            val id = shortcutId(conv)
            if (!id.startsWith(ConversationIdentityCore.PREFIX)) {
                conv.shortcutPushed = false
                return false
            }
            val launch = targetIntent(context, conv, sm) ?: return false
            val already = sm.getShortcuts(MATCH_OWN_SHORTCUTS)
                .any { it.id == id && sameTarget(it.intent, launch) }
            if (already) {
                conv.shortcutPushed = true
                return true
            }
            if (sm.isRateLimitingActive) {
                conv.shortcutPushed = false
                conv.learningStatus = "系统 shortcut 限流：本次使用普通消息通知"
                return false
            }
            val avatar = conv.displayLargeIcon(Prefs.isCircularAvatarEnabled(context))
            val person = Person.Builder()
                .setName(conv.title)
                .setKey(ConversationPersonKeys.participant(id))
                .setBot(false)
                .apply { avatar?.let { setIcon(it) } }
                .build()
            val shortcut = ShortcutInfo.Builder(context, id)
                .setShortLabel(conv.title)
                .setLongLabel(conv.title)
                .setLongLived(true)
                .setIntent(launch)
                .setPersons(arrayOf(person))
                .setCategories(setOf("android.shortcut.conversation"))
                .setLocusId(LocusId(id))
                .apply { avatar?.let { setIcon(it) } }
                .build()
            sm.pushDynamicShortcut(shortcut)
            conv.shortcutPushed = isTargetPublished(context, conv)
            conv.shortcutPushed
        } catch (_: RuntimeException) {
            conv.shortcutPushed = false
            Log.w(TAG, "Shortcut publication failed")
            false
        }
    }

    private fun trampolineIntent(context: Context, conv: Conversation): Intent =
        Intent(context, BubbleTrampolineActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(BubbleTrampolineActivity.EXTRA_NID, conv.nid)
            .putExtra(BubbleTrampolineActivity.EXTRA_SOURCE_USER_ID, conv.sourceUserId)
            .putExtra("snapshot", conv.routeToken)

    fun retireSupersededShortcut(context: Context, id: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || id.isBlank()) return
        try {
            val sm = context.getSystemService(ShortcutManager::class.java) ?: return
            sm.removeDynamicShortcuts(listOf(id))
            sm.removeLongLivedShortcuts(listOf(id))
        } catch (_: RuntimeException) {
            Log.w(TAG, "Superseded shortcut cleanup failed")
        }
    }

    /** Preserve cached/long-lived shortcuts so per-conversation system settings survive dismissals. */
    fun remove(context: Context, nid: Int, sourceUserId: Int): Boolean = true
    fun removeAll(context: Context, convs: List<Conversation>) = Unit
    fun pruneOrphans(context: Context) = Unit
}
