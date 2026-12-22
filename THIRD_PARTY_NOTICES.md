# Third-party notices and provenance

This file distinguishes bundled dependencies/material from research references. It is not a substitute for the license texts shipped by dependency authors.

## Runtime and build dependencies

QNE uses Android SDK/Gradle/Kotlin and Maven artifacts including AndroidX (Activity, Car App, Compose, Core, Lifecycle, Navigation 3, Navigation Event, Room), Material icons, Square OkHttp/MockWebServer, JUnit, KSP, and the Android Gradle Plugin. These are separately licensed by their copyright holders, predominantly under Apache License 2.0; JUnit 4 is licensed under Eclipse Public License 1.0. Transitive dependencies may carry additional compatible notices. Gradle/Maven metadata and packaged `META-INF` notices are authoritative for the resolved version. QNE does not relicense those components under GPL-3.0-only; GPLv3 section 7 and each component's own terms continue to apply.

Before a release, generate/review the resolved dependency graph (`./gradlew :app:dependencies`) and retain upstream `META-INF` license/notice resources. Do not strip dependency notices during packaging.

## Base codebase and provenance

- **WeChat Notify Evolution (WNE)**, Copyright (C) 2025-2026 huimao28 and contributors, licensed under GNU GPL v3.0 only (`GPL-3.0-only`). QNE reuses WNE's standalone notification-listener foundation, Material 3 Expressive UI, encrypted local history, multi-provider AI assistant, Android Auto compatibility layer, optional keep-alive, and privacy-safe diagnostics.
- **OpenMinis Provider configuration framework**, Copyright (C) OpenMinis contributors, licensed under GNU GPL v3.0 only (`GPL-3.0-only`). Adapted in `AiProviders.kt`, `AiConfig.kt`, and Provider-management screens for OpenAI-compatible providers with Android Keystore AES-GCM secret storage.

## Research and acknowledgements — no copied code

- **Nevolution**, Oasis Feng and contributors. Studied as prior art for the notification-evolution concept. QNE is a standalone implementation using public Android APIs without Nevo SDK integration.
- **QQ-Notify-Evolution (企鹅通知进化)**, ichenhe and contributors (GNU AGPLv3). Consulted as a behavioral and notification-format reference for QQ / TIM channels, special-care notifications, QZone notifications, linked accounts, and avatar caching. No source code, build artifacts, or artwork from QQ-Notify-Evolution are copied into QNE.
- **Fahrmony**, nexen33 and contributors (CC BY-NC 4.0). Used only for Android Auto messaging-notification behavioral comparison; no code or assets are copied or distributed.

These acknowledgements do not imply endorsement.

## Icons and trademarks

All bundled launcher and status-bar vector drawables in QNE are original project artwork licensed under `GPL-3.0-only`. Runtime notification avatars/icons obtained from installed QQ or TIM instances are user/device data cached transiently on-device through Android APIs; they are not checked into or distributed with QNE.

Android, QQ, TIM, QZone, Tencent, Nevolution, and other names/marks belong to their respective owners. Their mention identifies compatibility or provenance only; it does not imply affiliation or endorsement.
