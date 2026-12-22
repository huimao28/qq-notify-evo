# v1.0.0

## 首个独立发行版：QQ / TIM 通知进化（GPL-3.0-only）

- **双源解析与五渠道通知**：支持 QQ 标准版（`com.tencent.mobileqq`）与 TIM（`com.tencent.tim`），独立实现私聊、群聊、特别关心、QQ 空间动态/特别关心动态、关联 QQ 号、多联系人合并通知与隐藏详情识别，分渠道发布 `MessagingStyle` 会话通知。
- **头像缓存与圆形头像兼容**：新增哈希隔离的私有头像缓存（内存 LRU + 磁盘 PNG）与圆形头像裁剪，解决 QQ 合并通知丢头像与部分厂商方形头像裁切问题。
- **气泡内直达聊天与自动学习**：支持系统气泡 trampoline 及限频自动/手动学习 QQ / TIM 公开会话入口。
- **完整继承现代底座能力**：包含稳定不可逆 HMAC 会话 ID、活跃会话统一折叠、本地加密消息记录与搜索筛选、BYOK 多 Provider 流式 AI 对话总结、Android Auto 真实连接检测与可选模拟动作、隐私安全诊断中心、可选前台保活以及 Material 3 Expressive UI。
