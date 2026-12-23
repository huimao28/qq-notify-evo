/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

/** Supported upstream Tencent messaging packages. */
enum class QqSourceApp(
    val packageName: String,
    val wireName: String,
    val displayName: String,
    val launcherClass: String,
    val brandColorArgb: Int,
) {
    QQ(
        packageName = "com.tencent.mobileqq",
        wireName = "qq",
        displayName = "QQ",
        launcherClass = "com.tencent.mobileqq.activity.SplashActivity",
        brandColorArgb = 0xFF12B7F5.toInt(),
    ),
    TIM(
        packageName = "com.tencent.tim",
        wireName = "tim",
        displayName = "TIM",
        launcherClass = "com.tencent.mobileqq.activity.SplashActivity",
        brandColorArgb = 0xFF0084FF.toInt(),
    );

    companion object {
        fun fromPackage(packageName: String?): QqSourceApp? =
            entries.firstOrNull { it.packageName == packageName }

        fun fromWireName(wireName: String?): QqSourceApp? =
            entries.firstOrNull { it.wireName == wireName }

        fun isSupportedPackage(packageName: String?): Boolean = fromPackage(packageName) != null
    }
}
