/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QqNotificationParserTest {

    @Test
    fun qqHiddenMessageDetected() {
        val parsed = QqNotificationParser.parse(
            sourceApp = QqSourceApp.QQ,
            title = "QQ",
            content = "你收到了3条新消息",
            ticker = "QQ: 你收到了3条新消息",
        )
        assertEquals(ParsedQqNotification.HiddenMessage(QqSourceApp.QQ), parsed)
    }

    @Test
    fun timHiddenMessageDetected() {
        val parsed = QqNotificationParser.parse(
            sourceApp = QqSourceApp.TIM,
            title = "TIM",
            content = "你收到了2条新消息",
            ticker = "你收到了2条新消息",
        )
        assertEquals(ParsedQqNotification.HiddenMessage(QqSourceApp.TIM), parsed)
    }

    @Test
    fun qqPrivateMessageSingleAndSpecialAndMulti() {
        val single = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "小明",
            content = "晚上一起吃饭？",
            ticker = "小明: 晚上一起吃饭？",
        ) as ParsedQqNotification.PrivateMessage
        assertEquals("小明", single.sender)
        assertEquals("晚上一起吃饭？", single.message)
        assertFalse(single.special)
        assertEquals(1, single.unreadCount)
        assertFalse(single.mergedMultiContact)

        val specialMulti = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "[特别关心]小红(4条新消息)",
            content = "到家了吗",
            ticker = "[特别关心]小红(4条新消息): 到家了吗",
        ) as ParsedQqNotification.PrivateMessage
        assertEquals("小红", specialMulti.sender)
        assertEquals("到家了吗", specialMulti.message)
        assertTrue(specialMulti.special)
        assertEquals(4, specialMulti.unreadCount)
        assertTrue(specialMulti.explicitCount)
    }

    @Test
    fun qqMergedMultiContactPrivateExtractsRealBodyFromTicker() {
        val merged = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "QQ",
            content = "有 2 个联系人给你发过来5条新消息",
            ticker = "张三: 明天几点开会",
        ) as ParsedQqNotification.PrivateMessage
        assertEquals("张三", merged.sender)
        assertEquals("明天几点开会", merged.message)
        assertTrue(merged.mergedMultiContact)
    }

    @Test
    fun qqGroupMessageClassicSpecialAndMerged() {
        val classic = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "技术交流群(6条新消息)",
            content = "[特别关心]Alice: PR 合并了",
            ticker = "技术交流群(6条新消息): [特别关心]Alice: PR 合并了",
        ) as ParsedQqNotification.GroupMessage
        assertEquals("技术交流群", classic.groupName)
        assertEquals("Alice", classic.sender)
        assertEquals("PR 合并了", classic.message)
        assertTrue(classic.special)
        assertEquals(6, classic.unreadCount)
        assertFalse(classic.mergedMultiContact)

        val merged = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "QQ",
            content = "有 3 个联系人给你发过来8条新消息",
            ticker = "后端群: Bob: 线上已恢复",
        ) as ParsedQqNotification.GroupMessage
        assertEquals("后端群", merged.groupName)
        assertEquals("Bob", merged.sender)
        assertEquals("线上已恢复", merged.message)
        assertTrue(merged.mergedMultiContact)
    }

    @Test
    fun qqQZoneNormalAndSpecialPost() {
        val normal = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "QQ空间动态(共3条未读)",
            content = "小明赞了你的说说",
            ticker = "小明赞了你的说说",
        ) as ParsedQqNotification.QZoneMessage
        assertEquals("小明赞了你的说说", normal.content)
        assertEquals(3, normal.unreadCount)
        assertTrue(normal.explicitCount)

        val special = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "QQ空间动态",
            content = "【特别关心】小红：今天天气真好",
            ticker = "【特别关心】小红：今天天气真好",
        ) as ParsedQqNotification.QZoneSpecialPost
        assertEquals("【特别关心】小红：今天天气真好", special.content)
    }

    @Test
    fun qqAndTimBindingAccountMessages() {
        val qqBinding = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "关联QQ号 (3条新消息)",
            content = "老王:文件发你了",
            ticker = "关联QQ号-老王:文件发你了",
        ) as ParsedQqNotification.BindingAccountMessage
        assertEquals("老王", qqBinding.sender)
        assertEquals("文件发你了", qqBinding.message)
        assertEquals(3, qqBinding.unreadCount)

        val timBinding = QqNotificationParser.parse(
            QqSourceApp.TIM,
            title = "关联QQ号 (2条新消息)",
            content = "同事A:请查收",
            ticker = "关联QQ号-同事A:请查收",
        ) as ParsedQqNotification.BindingAccountMessage
        assertEquals("同事A", timBinding.sender)
        assertEquals("请查收", timBinding.message)
        assertEquals(2, timBinding.unreadCount)
    }

    @Test
    fun timGroupAndPrivateMessages() {
        val group = QqNotificationParser.parse(
            QqSourceApp.TIM,
            title = "研发部 (5条新消息)",
            content = "[有关注的内容]李四: 版本发版了",
            ticker = "李四(研发部):版本发版了",
        ) as ParsedQqNotification.GroupMessage
        assertEquals("研发部", group.groupName)
        assertEquals("李四", group.sender)
        assertEquals("版本发版了", group.message)
        assertTrue(group.special)
        assertEquals(5, group.unreadCount)

        val direct = QqNotificationParser.parse(
            QqSourceApp.TIM,
            title = "[特别关心]王五 (2条新消息)",
            content = "收到请回复",
            ticker = "王五: 收到请回复",
        ) as ParsedQqNotification.PrivateMessage
        assertEquals("王五", direct.sender)
        assertEquals("收到请回复", direct.message)
        assertTrue(direct.special)
        assertEquals(2, direct.unreadCount)
    }

    @Test
    fun modernNtQqFallbackWithoutTicker() {
        val group = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "家人群",
            content = "[3条]妈妈: 回家吃饭",
            ticker = null,
        ) as ParsedQqNotification.GroupMessage
        assertEquals("家人群", group.groupName)
        assertEquals("妈妈", group.sender)
        assertEquals("回家吃饭", group.message)
        assertEquals(3, group.unreadCount)

        val direct = QqNotificationParser.parse(
            QqSourceApp.QQ,
            title = "阿明",
            content = "[2条]在吗",
            ticker = null,
        ) as ParsedQqNotification.PrivateMessage
        assertEquals("阿明", direct.sender)
        assertEquals("在吗", direct.message)
        assertEquals(2, direct.unreadCount)

        // Generic non-chat notification without ticker should be ignored.
        assertNull(QqNotificationParser.parse(QqSourceApp.QQ, "QQ", "正在后台运行", null))
    }

    @Test
    fun notificationIdIsDeterministicAndSharesChatScopeAcrossDirectAndGroup() {
        val qqDirect = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.DIRECT, "Rare计划交流群6群")
        val qqDirect2 = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.DIRECT, "Rare计划交流群6群")
        val qqGroup = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.GROUP, "Rare计划交流群6群")
        val timGroup = QqNotificationIdPolicy.notificationId(QqSourceApp.TIM, ConversationType.GROUP, "Rare计划交流群6群")
        val qzoneId = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.QZONE, "Rare计划交流群6群")
        val bindingId = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.BINDING, "Rare计划交流群6群")
        assertEquals(qqDirect, qqDirect2)
        assertEquals(qqDirect, qqGroup)
        assertNotEquals(qqGroup, timGroup)
        assertNotEquals(qqGroup, qzoneId)
        assertNotEquals(qqGroup, bindingId)
        assertTrue(qqDirect >= 20_000)
    }

    @Test
    fun mergeConversationTypePromotesDirectToGroupAndKeepsGroupSticky() {
        assertEquals(
            ConversationType.DIRECT,
            QqNotificationIdPolicy.mergeConversationType(ConversationType.UNKNOWN, ConversationType.DIRECT),
        )
        assertEquals(
            ConversationType.GROUP,
            QqNotificationIdPolicy.mergeConversationType(ConversationType.DIRECT, ConversationType.GROUP),
        )
        assertEquals(
            ConversationType.GROUP,
            QqNotificationIdPolicy.mergeConversationType(ConversationType.GROUP, ConversationType.DIRECT),
        )
        assertEquals(
            ConversationType.QZONE,
            QqNotificationIdPolicy.mergeConversationType(ConversationType.UNKNOWN, ConversationType.QZONE),
        )
    }

    @Test
    fun channelPolicyRoutesFiveChannelsCorrectly() {
        assertEquals(QqChannelPolicy.CHANNEL_FRIEND, QqChannelPolicy.parentChannelFor(ConversationType.DIRECT, false, true))
        assertEquals(QqChannelPolicy.CHANNEL_SPECIAL, QqChannelPolicy.parentChannelFor(ConversationType.DIRECT, true, false))
        assertEquals(QqChannelPolicy.CHANNEL_GROUP, QqChannelPolicy.parentChannelFor(ConversationType.GROUP, false, true))
        assertEquals(QqChannelPolicy.CHANNEL_SPECIAL, QqChannelPolicy.parentChannelFor(ConversationType.GROUP, true, true))
        assertEquals(QqChannelPolicy.CHANNEL_GROUP, QqChannelPolicy.parentChannelFor(ConversationType.GROUP, true, false))
        assertEquals(QqChannelPolicy.CHANNEL_QZONE, QqChannelPolicy.parentChannelFor(ConversationType.QZONE, false, true))
        assertEquals(QqChannelPolicy.CHANNEL_QZONE, QqChannelPolicy.parentChannelFor(ConversationType.QZONE_SPECIAL, true, true))
        assertEquals(QqChannelPolicy.CHANNEL_BINDING, QqChannelPolicy.parentChannelFor(ConversationType.BINDING, false, true))
    }

    @Test
    fun unreadTrimRespectsExplicitCountAndMaxCap() {
        val list = mutableListOf(
            ChatMessage("m1", "a", 1),
            ChatMessage("m2", "a", 2),
            ChatMessage("m3", "a", 3),
            ChatMessage("m4", "a", 4),
        )
        QqUnreadTrimPolicy.trimInPlace(list, reportedUnreadCount = 2, explicitCount = true)
        assertEquals(listOf("m3", "m4"), list.map { it.text })
    }

    @Test
    fun avatarCacheKeyHashesIdentityWithoutLeakingName() {
        val key = AvatarCachePolicy.cacheKey(QqSourceApp.QQ, "DIRECT", "绝密联系人123")
        assertEquals(32, key.length)
        assertFalse(key.contains("绝密"))
        assertFalse(key.contains("123"))
        assertEquals(key, AvatarCachePolicy.cacheKey(QqSourceApp.QQ, "DIRECT", "绝密联系人123"))
        assertNotEquals(key, AvatarCachePolicy.cacheKey(QqSourceApp.TIM, "DIRECT", "绝密联系人123"))
        assertTrue(AvatarCachePolicy.isExpired(1_000L, 1_000L + AvatarCachePolicy.DEFAULT_TTL_MILLIS + 1L))
        assertFalse(AvatarCachePolicy.isExpired(1_000L, 1_000L + 60_000L))
    }

    @Test
    fun shortcutTargetCoreExtractsAndRestoresQqRoute() {
        val route = ShortcutTargetCore.extractRoute(
            sourceApp = QqSourceApp.QQ,
            rawExtras = mapOf(
                ShortcutTargetCore.EXTRA_UIN to "12345678",
                ShortcutTargetCore.EXTRA_UIN_TYPE to 0,
                ShortcutTargetCore.EXTRA_PEER_ID to "u_peer_1",
                ShortcutTargetCore.EXTRA_CHAT_TYPE to 1,
                ShortcutTargetCore.EXTRA_CHAT_NAME to "小明",
                "fragment_id" to 1,
                "unsupported_obj" to Any(),
                "oversized" to "x".repeat(3000),
            ),
            targetClass = QqSourceApp.QQ.launcherClass,
            action = "com.tencent.mobileqq.action.MAINACTIVITY",
            fallbackTitle = "小明",
        )
        assertNotNull(route)
        assertEquals("12345678", route!!.uin)
        assertEquals(0, route.uinType)
        assertEquals("u_peer_1", route.peerId)
        assertEquals(1, route.extras[ShortcutTargetCore.EXTRA_CHAT_TYPE])
        assertEquals("小明", route.extras[ShortcutTargetCore.EXTRA_CHAT_NAME])
        assertEquals(1, route.extras["fragment_id"])
        assertEquals(true, route.extras[ShortcutTargetCore.EXTRA_OPEN_CHAT_FRAGMENT])
        assertFalse(route.extras.containsKey("unsupported_obj"))
        assertFalse(route.extras.containsKey("oversized"))
        assertEquals(ShortcutTargetCore.Kind.DIRECT, ShortcutTargetCore.kind(route, true, true))
        assertEquals(ShortcutTargetCore.Kind.TRAMPOLINE, ShortcutTargetCore.kind(route, false, true))
        assertEquals(ShortcutTargetCore.Kind.TRAMPOLINE, ShortcutTargetCore.kind(route, true, false))

        // Legacy v1.0.0 shortcut without ROUTE_VERSION is not restored so v1.0.1 re-learns full extras.
        val legacyRestored = ShortcutTargetCore.restorableRoute(
            stableId = "conv_v2_abc",
            sourceApp = QqSourceApp.QQ,
            candidates = listOf(
                ShortcutTargetCore.OwnShortcut(
                    id = "conv_v2_abc",
                    componentPackage = QqSourceApp.QQ.packageName,
                    componentClass = QqSourceApp.QQ.launcherClass,
                    extras = mapOf(
                        ShortcutTargetCore.EXTRA_UIN to "12345678",
                        ShortcutTargetCore.EXTRA_UIN_TYPE to 1,
                    ),
                )
            ),
        )
        assertNull(legacyRestored)

        // v1.0.1 shortcut with ROUTE_VERSION restores full NT QQ extras cleanly.
        val restored = ShortcutTargetCore.restorableRoute(
            stableId = "conv_v2_abc",
            sourceApp = QqSourceApp.QQ,
            candidates = listOf(
                ShortcutTargetCore.OwnShortcut(
                    id = "conv_v2_abc",
                    componentPackage = QqSourceApp.QQ.packageName,
                    componentClass = QqSourceApp.QQ.launcherClass,
                    action = "com.tencent.mobileqq.action.MAINACTIVITY",
                    extras = mapOf(
                        ShortcutTargetCore.EXTRA_UIN to "12345678",
                        ShortcutTargetCore.EXTRA_UIN_TYPE to 0,
                        ShortcutTargetCore.EXTRA_PEER_ID to "u_peer_1",
                        ShortcutTargetCore.EXTRA_CHAT_TYPE to 1,
                        ShortcutTargetCore.EXTRA_CHAT_NAME to "小明",
                        ShortcutTargetCore.EXTRA_OPEN_CHAT_FRAGMENT to true,
                        ShortcutTargetCore.EXTRA_ROUTE_VERSION to ShortcutTargetCore.ROUTE_VERSION,
                    ),
                )
            ),
        )
        assertNotNull(restored)
        assertEquals("12345678", restored!!.uin)
        assertEquals(1, restored.extras[ShortcutTargetCore.EXTRA_CHAT_TYPE])
        assertEquals("小明", restored.extras[ShortcutTargetCore.EXTRA_CHAT_NAME])
        assertFalse(restored.extras.containsKey(ShortcutTargetCore.EXTRA_ROUTE_VERSION))
    }
}
