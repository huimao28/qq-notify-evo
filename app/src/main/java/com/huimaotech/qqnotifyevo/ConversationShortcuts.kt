/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/** Publishes stable long-lived Android conversation shortcuts for QQ/TIM conversations. */
object ConversationShortcuts {
    private const val TAG = "QNE.Shortcuts"
    private const val MATCH_OWN_SHORTCUTS = ShortcutManager.FLAG_MATCH_DYNAMIC or
        ShortcutManager.FLAG_MATCH_CACHED or ShortcutManager.FLAG_MATCH_PINNED

    private data class CachedVerbatimRoute(
        val sourceApp: QqSourceApp,
        val intent: Intent,
        val generation: Long,
    )

    // Process-memory only: verbatim validated copies of QQ/TIM callback intents, keyed by stableId.
    // Preserves full QQ/TIM Bundle, flags, action, data, and categories without stripping extras.
    private val verbatimRoutes = ConcurrentHashMap<String, CachedVerbatimRoute>()
    private val pushedGenerations = ConcurrentHashMap<String, Long>()
    private var generationCounter = 0L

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

    /**
     * Validates a QQ/TIM OnFinished callback Intent and returns a verbatim copy bound to the
     * verified exported Activity component (preserving all flags, categories, data, and extras).
     */
    internal fun validateAndCopyCallbackIntent(
        context: Context,
        intent: Intent?,
        sourceApp: QqSourceApp,
    ): Intent? {
        val source = intent ?: return null
        val component = source.component ?: return null
        if (component.packageName != sourceApp.packageName) return null
        val info = try {
            context.packageManager.getActivityInfo(component, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        } catch (_: SecurityException) {
            return null
        } catch (_: RuntimeException) {
            return null
        }
        val access = ShortcutTargetCore.LauncherAccess(
            exported = info.exported,
            activityEnabled = info.enabled,
            applicationEnabled = info.applicationInfo.enabled,
            permission = info.permission,
        )
        if (!access.usable) return null
        return Intent(source).setComponent(ComponentName(info.packageName, info.name))
    }

    internal fun putLearnedIntent(stableId: String, sourceApp: QqSourceApp, validatedIntent: Intent) {
        if (stableId.isBlank()) return
        val gen = synchronized(this) { ++generationCounter }
        val stamped = Intent(validatedIntent).putExtra(
            ShortcutTargetCore.EXTRA_ROUTE_VERSION,
            ShortcutTargetCore.ROUTE_VERSION,
        )
        verbatimRoutes[stableId] = CachedVerbatimRoute(sourceApp, stamped, gen)
    }

    internal fun getLearnedIntent(context: Context, conv: Conversation): Intent? {
        val id = shortcutId(conv)
        val cached = verbatimRoutes[id] ?: return null
        if (cached.sourceApp != conv.sourceApp) return null
        return validateAndCopyCallbackIntent(context, cached.intent, conv.sourceApp)
    }

    /**
     * Restores a previously published direct QQ/TIM shortcut from ShortcutManager into process
     * memory so restarts, upgrades, and notification dismissals never clobber the direct route
     * or re-trigger automatic PendingIntent.send() learning.
     */
    internal fun restoreLearnedRoute(
        context: Context,
        sm: ShortcutManager,
        conv: Conversation,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || conv.conversationStableId.isBlank()) {
            return false
        }
        val id = shortcutId(conv)
        val alreadyCached = verbatimRoutes[id]?.sourceApp == conv.sourceApp
        if (alreadyCached && conv.learnedRoute != null) {
            conv.autoLearningConsidered = true
            return true
        }
        val existing = try {
            sm.getShortcuts(MATCH_OWN_SHORTCUTS).firstOrNull { it.id == id }
        } catch (_: RuntimeException) {
            null
        } ?: return false
        val shortcutIntent = existing.intent ?: return false
        val validated = validateAndCopyCallbackIntent(context, shortcutIntent, conv.sourceApp)
            ?: return false
        if (!alreadyCached) {
            val gen = synchronized(this) { ++generationCounter }
            verbatimRoutes[id] = CachedVerbatimRoute(conv.sourceApp, Intent(validated), gen)
            pushedGenerations[id] = gen
        }
        if (conv.learnedRoute == null) {
            val extras = extractPrimitiveExtras(validated.extras)
            val ownShortcut = ShortcutTargetCore.OwnShortcut(
                id = existing.id,
                componentPackage = validated.component?.packageName,
                componentClass = validated.component?.className,
                action = validated.action,
                dataUri = validated.dataString,
                extras = extras,
            )
            conv.learnedRoute = ShortcutTargetCore.restorableRoute(id, conv.sourceApp, listOf(ownShortcut))
                ?: ShortcutTargetCore.extractRoute(
                    sourceApp = conv.sourceApp,
                    rawExtras = extras.filterKeys { it != ShortcutTargetCore.EXTRA_ROUTE_VERSION },
                    targetClass = validated.component?.className,
                    action = validated.action,
                    dataUri = validated.dataString,
                    fallbackTitle = conv.title,
                )
        }
        conv.autoLearningConsidered = true
        conv.learningStatus = "已从本机系统 Shortcut 恢复直达会话"
        return true
    }

    internal fun hasLearnedDirectRoute(context: Context, conv: Conversation): Boolean {
        if (getLearnedIntent(context, conv) != null) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && conv.conversationStableId.isNotBlank()) {
            val sm = context.getSystemService(ShortcutManager::class.java)
            if (sm != null && restoreLearnedRoute(context, sm, conv)) {
                return true
            }
        }
        return conv.learnedRoute != null
    }

    internal fun clearLearnedIntents() {
        verbatimRoutes.clear()
        pushedGenerations.clear()
    }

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

    /**
     * Builds a strictly privacy-safe structural summary of a callback Intent:
     * component class, action, hasData, flags, and extra key:TypeName pairs ONLY.
     * Raw extra values, UINs, titles, and data URIs are NEVER included.
     */
    internal fun describeIntentSchema(intent: Intent?): String {
        if (intent == null) return "intent=null"
        val comp = intent.component?.shortClassName ?: "null"
        val action = intent.action ?: "null"
        val hasData = !intent.dataString.isNullOrEmpty()
        val flags = "0x" + Integer.toHexString(intent.flags)
        val extras = intent.extras ?: return "comp=$comp action=$action hasData=$hasData flags=$flags extras=none"
        val keys = try {
            extras.keySet()?.sorted().orEmpty()
        } catch (e: RuntimeException) {
            return "comp=$comp action=$action hasData=$hasData flags=$flags unparcelError=${e.javaClass.simpleName}"
        }
        val fields = keys.take(40).map { key ->
            val typeName = try {
                @Suppress("DEPRECATION")
                val value = extras.get(key)
                when (value) {
                    null -> "null"
                    is Bundle -> {
                        val sub = try {
                            value.keySet()?.sorted()?.take(10)?.joinToString(",").orEmpty()
                        } catch (e: RuntimeException) {
                            "err:${e.javaClass.simpleName}"
                        }
                        "Bundle($sub)"
                    }
                    else -> value.javaClass.simpleName
                }
            } catch (e: RuntimeException) {
                "err:${e.javaClass.simpleName}"
            }
            "$key:$typeName"
        }
        return "comp=$comp action=$action hasData=$hasData flags=$flags extras=[${fields.joinToString(", ")}]"
    }

    private fun targetIntent(
        context: Context,
        conv: Conversation,
        sm: ShortcutManager? = null,
    ): Intent? {
        if (!CurrentUserScope.accepts(conv) || conv.contentIntent == null) return null
        val directEnabled = Prefs.isLauncherControlEnabled(context) && Prefs.isDirectChatEnabled(context)
        if (directEnabled) {
            sm?.let { restoreLearnedRoute(context, it, conv) }
            getLearnedIntent(context, conv)?.let { return it }
            conv.learnedRoute?.let { route -> directIntent(context, route)?.let { return it } }
        }
        return trampolineIntent(context, conv)
    }

    internal fun directIntent(context: Context, route: LearnedQqRoute): Intent? {
        val component = resolvedComponent(context, route) ?: return null
        val action = route.action?.takeIf { it.isNotBlank() } ?: Intent.ACTION_MAIN
        return Intent(action).apply {
            setComponent(component)
            if (action == Intent.ACTION_MAIN) addCategory(Intent.CATEGORY_LAUNCHER)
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
            putExtra(ShortcutTargetCore.EXTRA_ROUTE_VERSION, ShortcutTargetCore.ROUTE_VERSION)
        }
    }

    fun isTargetPublished(context: Context, conv: Conversation): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val sm = context.getSystemService(ShortcutManager::class.java) ?: return false
            val id = shortcutId(conv)
            val published = sm.getShortcuts(MATCH_OWN_SHORTCUTS).any { it.id == id }
            if (!published) return false
            if (verbatimRoutes[id]?.sourceApp != conv.sourceApp) {
                restoreLearnedRoute(context, sm, conv)
            }
            val cached = verbatimRoutes[id] ?: return false
            cached.sourceApp == conv.sourceApp && pushedGenerations[id] == cached.generation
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
            val cached = verbatimRoutes[id]?.takeIf { it.sourceApp == conv.sourceApp }
            val existing = sm.getShortcuts(MATCH_OWN_SHORTCUTS).firstOrNull { it.id == id }
            val targetCurrent = if (cached != null && Prefs.isLauncherControlEnabled(context)) {
                pushedGenerations[id] == cached.generation && existing != null
            } else {
                conv.shortcutPushed && existing != null
            }
            val labelsMatch = existing != null && ShortcutTargetCore.labelsMatch(
                existingShortLabel = existing.shortLabel?.toString(),
                existingLongLabel = existing.longLabel?.toString(),
                expectedTitle = conv.title,
            )
            if (targetCurrent && labelsMatch) {
                conv.shortcutPushed = true
                return true
            }
            if (sm.isRateLimitingActive) {
                conv.shortcutPushed = targetCurrent
                if (!targetCurrent) {
                    conv.learningStatus = "系统 shortcut 限流：本次使用普通消息通知"
                }
                return targetCurrent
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
            if (cached != null && Prefs.isLauncherControlEnabled(context)) {
                pushedGenerations[id] = cached.generation
            } else {
                pushedGenerations.remove(id)
            }
            conv.shortcutPushed = sm.getShortcuts(MATCH_OWN_SHORTCUTS).any { it.id == id }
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
        verbatimRoutes.remove(id)
        pushedGenerations.remove(id)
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
