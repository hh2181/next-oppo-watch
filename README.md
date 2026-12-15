![NextOPPO Watch 封面｜OPPO Watch 3 Pro · A.142](docs/assets/nextoppo-watch-cover.png)

在手表上一站式激活临时 Root、部署 Zygisk + Vector、管理表盘、切换桌面和调整系统设置。适用于 **OPPO Watch 3 Pro（OWW211 / A.142）**。

## 特色 · 一键临时 Root + Zygisk / Vector

- **内置临时 Root 激活（`0.3.0` 新增）**：无需单独安装 TapRoot，也不用提前装 Magisk Manager 折腾小屏授权弹窗。激活完成后自动为 NextOPPO Watch 静默授予 Root 权限，并在激活前自动备份本机原版 `liblog.so`。
- **零外部二进制分发**：仓库与 APK 不内置 Magisk/Vector 二进制或闭源系统文件，首次激活时在手表端直接从官方 `Magisk-v30.7.apk` 校验解包并永久缓存到应用私有目录。
- **Zygisk + Vector 与内置桥接**：在表端校验资源、部署并激活 Zygisk + Vector，且支持一键静默安装内置的 4 Pro 桌面桥接模块。

## 功能

- **一键激活**　「启动」页内置临时 Root 激活、进度显示、Wi-Fi 快捷跳转、SaltPlayer 兼容配置与 Zygisk + Vector 软重启激活。
- **表盘管理**　导入本地表盘、调整轮播顺序、备份与恢复。
- **桌面切换**　在 3 Pro 和 4 Pro 桌面之间切换，支持一键安装内置桌面桥接，修复不兼容的组件（部分兼容，MCU 唤起可能有 Bug，需要有第三方桌面做备份）。
- **快捷功能**　方便的调整显示宽度，DPI 三档切换。
- **通知解锁**　解锁 OW 的通知白名单限制，让第三方应用能够顺利发出通知，如 QQ。
- **后台守护**　后台应用尝试保活与 Gboard 闲时清理（OW3 系列内存太小了不保证有很好的效果 w），附带安全 OEM 后台精简（也许并不安全）
- **原生设置**　支持调用打开被隐藏了的原生设置，尝试性修复不完整的无线调试。（安卓11的无线调试，不是tcpip 5555那种）

![查看调优页实机截图](docs/assets/nextoppo-watch-tuning.png)

## 警告
任何对系统的修改都会有风险，如果一个按钮你不知道是什么意思，别乱按。

## 下载与安装（`0.3.0`）

1. 在仓库的 **Releases** 下载主 APK（`NextOPPO-Watch-0.3.0-release.apk`）与 `r.sh`（或使用[网盘渠道点击下载](https://pan.quark.cn/s/375cea2f5f35#/)）。
2. **仅首次安装需要做一次 ADB 初始化**（重启后永久有效）：
   ```sh
   adb install NextOPPO-Watch-0.3.0-release.apk
   adb push r.sh /data/local/tmp/r.sh && adb shell chmod 755 /data/local/tmp/r.sh
   ```
   （Windows 也可直接运行 `tools/bootstrap/init-watch.cmd`）
3. 打开手表上的 **NextOPPO Watch →「资源」页**：
   - 手表能直连 GitHub 时直接点下载 `Magisk 30.7`；
   - 无法直连时，把官方 `Magisk-v30.7.apk`（要部署 Vector 则一并放 `Vector-v2.2-3080-Release.zip`）丢进手表 `/sdcard/Download/`，点「**扫描 /sdcard/Download**」自动校验并缓存运行时。
4. 回到「**启动**」页，点「**激活 Root**」，等待完成即可自动授权使用全部功能（之后每次重启脱离电脑直接点「激活 Root」即可）（如果你之前旧版本激活成功过临时root的话应该是不用再到电脑试的）。

使用双桌面切换前，按[使用指南](docs/guide.md)准备原签名桌面 APK 和备用桌面（建议 SquareLauncher3），桌面桥接可直接在应用内一键安装。

[使用指南](docs/guide.md) · [构建与签名](docs/guide.md#构建与-ci) · [GPL v3](LICENSE) · [第三方许可说明](THIRD_PARTY_NOTICES.md)
