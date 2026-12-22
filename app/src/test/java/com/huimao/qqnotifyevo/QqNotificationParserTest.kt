/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimao.qqnotifyevo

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
    fun notificationIdIsDeterministicAndScopedBySourceApp() {
        val qqId = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.DIRECT, "Alice")
        val qqId2 = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.DIRECT, "Alice")
        val timId = QqNotificationIdPolicy.notificationId(QqSourceApp.TIM, ConversationType.DIRECT, "Alice")
        val groupId = QqNotificationIdPolicy.notificationId(QqSourceApp.QQ, ConversationType.GROUP, "Alice")
        assertEquals(qqId, qqId2)
        assertNotEquals(qqId, timId)
        assertNotEquals(qqId, groupId)
        assertTrue(qqId >= 20_000)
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
        val route = ShortcutTargetCore.extractRoute(QqSourceApp.QQ, "12345678", 0, "u_peer_1")
        assertNotNull(route)
        assertEquals("12345678", route!!.uin)
        assertEquals(0, route.uinType)
        assertEquals("u_peer_1", route.peerId)
        assertEquals(ShortcutTargetCore.Kind.DIRECT, ShortcutTargetCore.kind(route, true, true))
        assertEquals(ShortcutTargetCore.Kind.TRAMPOLINE, ShortcutTargetCore.kind(route, false, true))
        assertEquals(ShortcutTargetCore.Kind.TRAMPOLINE, ShortcutTargetCore.kind(route, true, false))

        val restored = ShortcutTargetCore.restorableRoute(
            stableId = "conv_v2_abc",
            sourceApp = QqSourceApp.QQ,
            candidates = listOf(
                ShortcutTargetCore.OwnShortcut(
                    id = "conv_v2_abc",
                    componentPackage = QqSourceApp.QQ.packageName,
                    componentClass = QqSourceApp.QQ.launcherClass,
                    uin = "12345678",
                    uinType = 1,
                    peerId = null,
                )
            ),
        )
        assertEquals(LearnedQqRoute(QqSourceApp.QQ, "12345678", 1, null), restored)
    }
}
