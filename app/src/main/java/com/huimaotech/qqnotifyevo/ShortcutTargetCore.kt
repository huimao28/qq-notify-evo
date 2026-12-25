/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

/** Android-free shortcut routing policy for QQ/TIM bubble direct launch and trampoline fallback. */
object ShortcutTargetCore {
    const val EXTRA_UIN = "uin"
    const val EXTRA_UIN_TYPE = "uintype"
    const val EXTRA_UIN_NAME = "uinname"
    const val EXTRA_OPEN_CHAT_FRAGMENT = "open_chatfragment"
    const val EXTRA_PEER_ID = "key_peerId"
    const val EXTRA_CHAT_TYPE = "key_chat_type"
    const val EXTRA_CHAT_NAME = "key_chat_name"
    const val EXTRA_PEER_UID = "key_peer_uid"
    const val EXTRA_UID = "key_uid"
    const val EXTRA_ROUTE_VERSION = "qne_route_v"
    const val ROUTE_VERSION = 2

    private const val MAX_EXTRAS_COUNT = 64
    private const val MAX_STRING_EXTRA_LENGTH = 2048

    enum class Kind { DIRECT, TRAMPOLINE }

    data class LauncherAccess(
        val exported: Boolean,
        val activityEnabled: Boolean,
        val applicationEnabled: Boolean,
        val permission: String?,
    ) {
        val usable: Boolean
            get() = exported && activityEnabled && applicationEnabled && permission.isNullOrEmpty()
    }

    data class Target(
        val componentPackage: String,
        val componentClass: String,
        val action: String,
        val dataUri: String? = null,
        val categories: Set<String> = emptySet(),
        val extras: Map<String, Any> = emptyMap(),
    )

    data class OwnShortcut(
        val id: String,
        val componentPackage: String?,
        val componentClass: String?,
        val action: String? = null,
        val dataUri: String? = null,
        val extras: Map<String, Any> = emptyMap(),
    )

    fun kind(learnedRoute: LearnedQqRoute?, directChatEnabled: Boolean, launcherUsable: Boolean): Kind =
        if (learnedRoute != null &&
            (learnedRoute.uin.isNotEmpty() || !learnedRoute.dataUri.isNullOrEmpty()) &&
            directChatEnabled &&
            launcherUsable
        ) {
            Kind.DIRECT
        } else {
            Kind.TRAMPOLINE
        }

    fun sameTarget(actual: Target?, expected: Target): Boolean = actual == expected

    /** Keep only ShortcutInfo-persistable primitive extras with bounded key/value sizes. */
    fun filterPersistableExtras(rawExtras: Map<String, Any?>): Map<String, Any> {
        if (rawExtras.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, Any>()
        for ((key, value) in rawExtras) {
            if (result.size >= MAX_EXTRAS_COUNT) break
            if (key.isBlank() || key.length > 256 || value == null) continue
            when (value) {
                is String -> if (value.length <= MAX_STRING_EXTRA_LENGTH) result[key] = value
                is Int, is Long, is Boolean, is Double, is Float -> result[key] = value
                is Short -> result[key] = value.toInt()
                is Byte -> result[key] = value.toInt()
            }
        }
        return result
    }

    /**
     * Extract a public QQ/TIM route from a callback Intent's metadata and primitive extras.
     * Preserves all persistable primitive extras (e.g. NT QQ's key_chat_type, key_peerId,
     * uin, uintype, uinname, key_chat_name, fragment_id, open_chatfragment) so QQ/TIM opens
     * the real conversation rather than an empty chat fragment.
     */
    fun extractRoute(
        sourceApp: QqSourceApp,
        rawExtras: Map<String, Any?>,
        targetClass: String? = null,
        action: String? = null,
        dataUri: String? = null,
        fallbackTitle: String? = null,
    ): LearnedQqRoute? {
        val safeExtras = filterPersistableExtras(rawExtras).toMutableMap()
        val uin = asTrimmedString(safeExtras[EXTRA_UIN])
        val peerId = asTrimmedString(safeExtras[EXTRA_PEER_ID])
            .ifEmpty { asTrimmedString(safeExtras[EXTRA_PEER_UID]) }
            .ifEmpty { asTrimmedString(safeExtras[EXTRA_UID]) }
            .takeIf { it.isNotEmpty() }
        val resolvedUin = uin.ifEmpty { peerId.orEmpty() }
        val cleanDataUri = dataUri?.trim()?.takeIf { it.isNotEmpty() }

        if (resolvedUin.isEmpty() && cleanDataUri == null) return null

        val uinType = asIntOrNull(safeExtras[EXTRA_UIN_TYPE])
        if (resolvedUin.isNotEmpty() && EXTRA_UIN !in safeExtras) {
            safeExtras[EXTRA_UIN] = resolvedUin
        }
        if (EXTRA_OPEN_CHAT_FRAGMENT !in safeExtras && resolvedUin.isNotEmpty()) {
            safeExtras[EXTRA_OPEN_CHAT_FRAGMENT] = true
        }
        val cleanTitle = fallbackTitle?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitle != null) {
            if (EXTRA_UIN_NAME !in safeExtras && EXTRA_CHAT_NAME !in safeExtras) {
                safeExtras[EXTRA_UIN_NAME] = cleanTitle
            }
        }

        return LearnedQqRoute(
            sourceApp = sourceApp,
            uin = resolvedUin,
            uinType = uinType,
            peerId = peerId,
            targetClass = targetClass?.trim()?.takeIf { it.isNotEmpty() },
            action = action?.trim()?.takeIf { it.isNotEmpty() },
            dataUri = cleanDataUri,
            extras = safeExtras,
        )
    }

    /** Backwards-compatible overload for minimal tests and callers. */
    fun extractRoute(
        sourceApp: QqSourceApp,
        rawUin: Any?,
        rawUinType: Any?,
        rawPeerId: Any?,
    ): LearnedQqRoute? = extractRoute(
        sourceApp = sourceApp,
        rawExtras = mapOf(
            EXTRA_UIN to rawUin,
            EXTRA_UIN_TYPE to rawUinType,
            EXTRA_PEER_ID to rawPeerId,
        ),
    )

    /** Candidates are entries returned by this app's ShortcutManager only. */
    fun restorableRoute(
        stableId: String,
        sourceApp: QqSourceApp,
        candidates: Iterable<OwnShortcut>,
    ): LearnedQqRoute? = candidates
        .firstOrNull {
            it.id == stableId &&
                it.componentPackage == sourceApp.packageName &&
                !it.componentClass.isNullOrEmpty() &&
                asIntOrNull(it.extras[EXTRA_ROUTE_VERSION]) == ROUTE_VERSION
        }?.let { shortcut ->
            extractRoute(
                sourceApp = sourceApp,
                rawExtras = shortcut.extras.filterKeys { it != EXTRA_ROUTE_VERSION },
                targetClass = shortcut.componentClass,
                action = shortcut.action,
                dataUri = shortcut.dataUri,
            )
        }

    private fun asTrimmedString(value: Any?): String = when (value) {
        is String -> value.trim()
        is Long -> value.toString()
        is Int -> value.toString()
        else -> ""
    }

    private fun asIntOrNull(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }

    fun labelsMatch(
        existingShortLabel: String?,
        existingLongLabel: String?,
        expectedTitle: String,
    ): Boolean = existingShortLabel == expectedTitle && existingLongLabel == expectedTitle
}
