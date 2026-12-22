/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimao.qqnotifyevo

/** Android-free shortcut routing policy for QQ/TIM bubble direct launch and trampoline fallback. */
object ShortcutTargetCore {
    const val EXTRA_UIN = "uin"
    const val EXTRA_UIN_TYPE = "uintype"
    const val EXTRA_OPEN_CHAT_FRAGMENT = "open_chatfragment"
    const val EXTRA_PEER_ID = "key_peerId"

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
        val categories: Set<String> = emptySet(),
        val uin: String? = null,
        val uinType: Int? = null,
        val openChatFragment: Boolean? = null,
        val peerId: String? = null,
        val snapshot: String? = null,
        val nid: Int? = null,
        val sourceUserId: Int? = null,
    )

    data class OwnShortcut(
        val id: String,
        val componentPackage: String?,
        val componentClass: String?,
        val uin: String?,
        val uinType: Int?,
        val peerId: String?,
    )

    fun kind(learnedRoute: LearnedQqRoute?, directChatEnabled: Boolean, launcherUsable: Boolean): Kind =
        if (learnedRoute != null && learnedRoute.uin.isNotEmpty() && directChatEnabled && launcherUsable) {
            Kind.DIRECT
        } else {
            Kind.TRAMPOLINE
        }

    fun sameTarget(actual: Target?, expected: Target): Boolean = actual == expected

    /** Extract a public QQ/TIM route from a callback Intent's primitive extras (never logging raw values). */
    fun extractRoute(
        sourceApp: QqSourceApp,
        rawUin: Any?,
        rawUinType: Any?,
        rawPeerId: Any?,
    ): LearnedQqRoute? {
        val uin = when (rawUin) {
            is String -> rawUin.trim()
            is Long -> rawUin.toString()
            is Int -> rawUin.toString()
            else -> ""
        }
        val peerId = (rawPeerId as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedUin = uin.ifEmpty { peerId.orEmpty() }
        if (resolvedUin.isEmpty()) return null
        val uinType = when (rawUinType) {
            is Int -> rawUinType
            is Long -> rawUinType.toInt()
            is String -> rawUinType.toIntOrNull()
            else -> null
        }
        return LearnedQqRoute(
            sourceApp = sourceApp,
            uin = resolvedUin,
            uinType = uinType,
            peerId = peerId,
        )
    }

    /** Candidates are entries returned by this app's ShortcutManager only. */
    fun restorableRoute(
        stableId: String,
        sourceApp: QqSourceApp,
        candidates: Iterable<OwnShortcut>,
    ): LearnedQqRoute? = candidates
        .firstOrNull {
            it.id == stableId &&
                it.componentPackage == sourceApp.packageName &&
                it.componentClass == sourceApp.launcherClass &&
                !it.uin.isNullOrEmpty()
        }?.let {
            LearnedQqRoute(
                sourceApp = sourceApp,
                uin = requireNotNull(it.uin),
                uinType = it.uinType,
                peerId = it.peerId,
            )
        }
}
