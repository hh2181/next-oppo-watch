# NextOPPO Watch 使用指南

面向 **OPPO Watch 3 Pro（`OWW211` / `OWW211_11_A.142` / `armeabi-v7a`）** 的手表端开源工具箱，采用纯 Java、原生 View 与 Gradle Wrapper 多模块架构。

> **免责声明与前置说明**
> - 所有 Root 激活、部署与桌面切换操作均限定在 `OWW211`、`OWW211_11_A.142`、内核 `5.4.134-perf-00522-gb29f81177a79`、`armeabi-v7a` 下执行，不涉及 `/boot`、`/vbmeta`、`/system`、`/vendor` 或 MCU 固件刷写；所有临时 Root 改动仅驻留内存，重启即完全恢复原状。
> - **本仓库与 Release APK 不分发 Magisk/Vector 二进制、闭源 OPPO 系统 APK 或 `liblog.so`。** Magisk 30.7 运行时文件会在手表端从官方 `Magisk-v30.7.apk` 按 SHA-256 校验解包并缓存；干净原版 `liblog.so` 在激活前由手表本机 `/system/lib/liblog.so` 自动备份。

## 功能概览（当前版本 `0.3.0`）

- **启动**：内置临时 Root 激活引擎（独立 `:runner` 进程、同开机写入防重入锁、Wi-Fi 状态自动恢复、SaltPlayer 兼容配置），激活完成后自动在 `/data/adb/magisk.db` 为 NextOPPO Watch 自身写入静默放行策略（无需先安装 Magisk Manager 或在小屏点授权弹窗）；同时支持 Zygisk + Vector 软重启激活与合并日志查看/复制。
- **桌面**：查看已安装桌面版本、四库代际、默认 HOME 与 4 Pro 桥接状态，支持一键静默安装主包内置的桌面桥接模块，以及 Watch 3 Pro（`30000`）与 Watch 4 Pro（`20002`）双桌面表端迁移与回退。
- **调优**：整合显示宽度（189 / 211 / 320 dp 及自定义）、无线 TLS 调试、通知解锁白名单、后台保护与 Gboard 闲时清理、OEM 冗余服务精简、隐藏充电全屏、原生设置入口与运行诊断。恢复原值及守护状态沿用 Root 私有数据目录。
- **表盘**：支持双代桌面表盘管理、主轮播与「更多」排序、本地 `.apk` / 引擎 `.zip` 装盘、安全卸载与同代快照备份回退，写入前严格校验 Room 代际与数据库完整性。
- **资源**：从官方 GitHub Releases 下载或扫描 `/sdcard/Download/` 校验 `Magisk-v30.7.apk` 与 `Vector-v2.2-3080-Release.zip`，自动缓存 Root 运行时，支持表端部署 Vector 运行时与一键安装内置桌面桥接。

## 首次配置与一键激活临时 Root

1. **一次性 ADB 推送 `r.sh`（每台手表只需执行一次，重启永久有效）**
   - 普通未 Root 应用无法直接写入 `/data/local/tmp/`。首次使用电脑或手机 ADB 安装 `NextOPPO-Watch-0.3.0-release.apk` 时，顺手推送 `tools/bootstrap/r.sh`：
     ```sh
     adb push tools/bootstrap/r.sh /data/local/tmp/r.sh
     adb shell chmod 755 /data/local/tmp/r.sh
     ```
   - Windows 用户也可直接运行 `tools/bootstrap/init-watch.cmd`（macOS/Linux 运行 `tools/bootstrap/init-watch.sh`），脚本会核对机型固件与 SHA-256。
2. **准备官方 `Magisk-v30.7.apk`（仅首次需要，之后永久缓存在 App 私有目录）**
   - 打开手表端「**资源**」页：
     - **在线下载**：手表可访问 GitHub 时直接点 `Magisk 30.7` 下方的「从 GitHub 下载」（强制 HTTPS 与官方域名校验）。
     - **本地离线导入**：无法直连 GitHub 时，将官方 `Magisk-v30.7.apk` 放入手表 `/sdcard/Download/`（或 `/sdcard/Download/NextOppoWatch/`），点击「**扫描 /sdcard/Download**」，应用按精确文件大小和完整 SHA-256 校验后自动提取 ARMv7 运行时并永久缓存。
3. **表端一键激活 Root**
   - 回到「**启动**」页，点击「**激活 Root**」，保持屏幕常亮；若出现系统 Wi-Fi 确认弹窗，手动允许（也可点击出现的「打开 Wi-Fi 设置」按钮辅助切换）。
   - 激活完成后应用自动静默授予自身 Root 权限，无需额外安装 Magisk Manager 即可直接使用调优、表盘、部署 Vector 与安装桌面桥接。
   - 若此前曾用其他方式激活了同一版本的 MagiskSU 30.7 但尚未给本应用授权，同样可在「启动」页点击「激活 Root」自动补齐自身静默授权。

## 资源下载、本地导入与 Vector 表端部署

1. 在手表端打开「**资源**」页，通过在线下载或 `/sdcard/Download/` 离线扫描准备好 `Magisk-v30.7.apk` 与 `Vector-v2.2-3080-Release.zip`。
2. 在「**启动**」页激活安全模式 Root（MagiskSU 30.7）后，回到「**资源**」页点击「**部署 Vector 运行时**」：
   - 从已校验的 `Magisk-v30.7.apk` 提取 `assets/stub.apk`（SHA-256 校验）至 `/data/adb/oww-vector/stub.apk`；
   - 释放内置激活脚本至 `/data/adb/oww-vector/activate.sh`（权限 `0700`，SHA-256 校验）；
   - 按 ARMv7 规则解包 `Vector-v2.2-3080-Release.zip`，逐文件校验包内 `.sha256`，随机生成 32 位 `dev_path` 替换 `daemon.apk` 与 `bin/dex2oat32` 占位符，写入 `/data/adb/oww-modules/zygisk_vector/`；
   - 保持磁盘 `/data/adb/modules` 为空（兼容冷重启安全检查），不覆盖既有 `/data/adb/lspd` 配置；
   - 按需自动安装官方完整版 `Magisk 30.7`（避免激活时 `magisk --boot-complete` 因缺少官方完整版而装出 1.0 提示壳）与 `org.matrix.vector.manager`。
3. 返回「**启动**」页，点击「**激活 Zygisk + Vector**」执行软重启。

> 说明：若 Vector 已在运行，需先冷重启回到安全 Root 状态再重新部署。若本机此前安装过不同签名的第三方 Magisk，请先卸载旧版 Magisk 再部署。

## 双桌面切换（Watch 3 Pro ↔ Watch 4 Pro）

本仓库不分发闭源系统安装包。使用双桌面切换前，请在手表内部共享存储创建 `/sdcard/Launcher/` 目录并放入两份官方原签名桌面 APK（切换前会校验固定 SHA-256）：

| 手表路径 | 版本 |
| --- | --- |
| `/sdcard/Launcher/Watch3Pro-A142.apk` | Watch 3 Pro A.142，版本号 `30000` |
| `/sdcard/Launcher/Watch4Pro-A291.apk` | Watch 4 Pro A.291，版本号 `20002` |

准备工作与步骤：

1. 安装 **SquareLauncher**（`com.ss.squarehome2`）作为切换与冷重启恢复入口。
2. 在「**资源**」页（或「桌面」页提示缺少桥接时）点击「**安装内置桌面桥接**」，通过 Root 静默安装主包内置的 `:bridge-xposed` 模块（`io.github.nextoppowatch.bridge`，由源码同次编译打入，无需单独下载；同时兼容旧包名 `io.github.oww211.watch4bridge`，但不可同时启用两个以免重复 Hook）。
3. 在「启动」页激活 Zygisk + Vector，在 **Vector 管理器**中为桌面桥接模块**仅勾选 `com.heytap.wearable.launcher`**。
4. 在「桌面」页选择目标版本。应用会备份当前四库与偏好设置、迁移共有字段与侧栏组件绑定，待桌面进程稳定且检测到 4 Pro 通知桥接生效后设为默认 HOME。若切换中断，可从 SquareLauncher 打开 NextOPPO Watch 点击「恢复上次切换」。

> 说明：手表整机冷重启后，需先重新激活 Root 与 Zygisk + Vector；冷启动 HOME 自动路由暂未纳入当前版本。

## 历史界面与显示宽度说明

- **显示宽度**：在「调优 → 显示宽度」可应用预设、自定义宽度或恢复原值；189 dp 使用 A.142 固件默认密度。
- **界面交互**：启动页采用独立状态卡片原地刷新并支持日志复制；标签页支持跟手滑动、松手吸附与表冠旋钮滚动，内容边距随显示宽度自适应。

## 构建与 CI

需要 JDK 17 或兼容版本，以及 Android SDK Platform 36 和 Build Tools 36.0.0。在仓库根目录执行：

```sh
./gradlew :app:assembleFossDebug :bridge-xposed:assembleDebug :shared-protocol:test :root-activator:testDebugUnitTest :root-backend:testDebugUnitTest :app:lintFossDebug :root-activator:lintDebug :bridge-xposed:lintDebug
```

Windows 使用 `gradlew.bat`。构建产物位置：
- 主程序：`app/build/outputs/apk/foss/debug/`（构建期自动编译 `:bridge-xposed` 并附带 `assets/companion/next-watch4-bridge.apk`）
- 伴生桥接：`bridge-xposed/build/outputs/apk/debug/`

仓库自带 GitHub Actions 工作流（`.github/workflows/build.yml`），在 `push`、`pull_request` 或手动触发 `workflow_dispatch` 时会自动编译、跑单测与 Lint 并上传调试签名 APK。

本地构建签名 Release 时，通过进程环境提供 `NEXTOPPO_RELEASE_KEYSTORE`（仓库外 PKCS12 密钥库的绝对路径）和 `NEXTOPPO_RELEASE_STORE_PASSWORD`。密钥别名默认是 `nextoppo-watch`，可以通过 `NEXTOPPO_RELEASE_KEY_ALIAS` 指定。两个模块的 Release 使用同一套配置。

```sh
./gradlew :app:assembleFossRelease :bridge-xposed:assembleRelease
```

主程序产物位于 `app/build/outputs/apk/foss/release/`，内附同次构建的 Release 伴生桥接 APK。独立桥接包位于 `bridge-xposed/build/outputs/apk/release/`。从调试签名迁移时，先备份应用数据，同包名旧包卸载后再安装签名 Release。

## 开源协议与第三方声明

本项目基于 [GNU General Public License v3.0](../LICENSE) 开源；上游组件声明与未分发外部组件边界详见 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。
