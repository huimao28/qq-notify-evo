# v1.0.2

## 修复消息气泡空白：完整复用 QQ / TIM 回调 Intent

- **原样保留回调 Intent（参考 PR #38）**：学习 QQ / TIM 会话入口时不再拆解重建基本类型 extras，而是经导出与权限校验后直接以 `Intent(returnedIntent)` 原样复制并缓存在进程内存中，完整保留新版 NT QQ 所需的嵌套 Bundle、flags、action、data 与所有内部参数，解决气泡内进入空白聊天页的问题。
- **未学习就绪前不发布残缺气泡**：仅在原样直达路由校验就绪（或用户开启“兼容模式：通过原通知入口打开”）时才附加气泡元数据。
- **新增脱敏回调结构诊断**：诊断中心新增「最近学习回调结构（脱敏）」（仅记录组件类名、flags 与 extra 键名/类型，不含任何聊天内容、QQ 号或昵称），便于后续兼容排查。

---

# v1.0.1

## 修复消息气泡打开 QQ 聊天空白 / 无标题问题

- **完整保留 QQ / TIM 回调路由参数**：修复 `v1.0.0` 学习气泡直达路由时仅保留 `uin`/`uintype`/`key_peerId`、丢弃新版 NT QQ 必需的 `key_chat_type`、`uinname`/`key_chat_name`、`fragment_id`、`action`/`dataUri` 等基本类型 extras 导致气泡内进入空聊天页的问题。
- **自动升级旧版 Shortcut**：为新版直达路由添加版本标记（`qne_route_v=2`），覆盖安装 `v1.0.1` 后收到新消息会自动重新学习完整路由参数并覆盖旧 Shortcut，无需手动清除。

---

# v1.0.0

## 首个独立发行版：QQ / TIM 通知进化（GPL-3.0-only）

- **双源解析与五渠道通知**：支持 QQ 标准版（`com.tencent.mobileqq`）与 TIM（`com.tencent.tim`），独立实现私聊、群聊、特别关心、QQ 空间动态/特别关心动态、关联 QQ 号、多联系人合并通知与隐藏详情识别，分渠道发布 `MessagingStyle` 会话通知。
- **头像缓存与圆形头像兼容**：新增哈希隔离的私有头像缓存（内存 LRU + 磁盘 PNG）与圆形头像裁剪，解决 QQ 合并通知丢头像与部分厂商方形头像裁切问题。
- **气泡内直达聊天与自动学习**：支持系统气泡 trampoline 及限频自动/手动学习 QQ / TIM 公开会话入口。
- **完整继承现代底座能力**：包含稳定不可逆 HMAC 会话 ID、活跃会话统一折叠、本地加密消息记录与搜索筛选、BYOK 多 Provider 流式 AI 对话总结、Android Auto 真实连接检测与可选模拟动作、隐私安全诊断中心、可选前台保活以及 Material 3 Expressive UI。
