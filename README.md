![NextOPPO Watch 封面｜OPPO Watch 3 Pro · A.142](docs/assets/nextoppo-watch-cover.png)

在手表上管理表盘、切换桌面和调整系统设置。适用于已 Root 的 **OPPO Watch 3 Pro（OWW211 / A.142）**。

## 特色 · Zygisk + Vector

在兼容的 Root 环境下，可以直接在手表上校验资源、部署并激活 Zygisk + Vector。「启动」页可查看 Root、Zygisk、Vector 的运行状态和日志，方便确认桌面桥接所需的环境

## 功能

- **表盘管理**　导入本地表盘、调整轮播顺序、备份与恢复。
- **桌面切换**　在 3 Pro 和 4 Pro 桌面之间切换，修复不兼容的组件（部分兼容，MCU唤起可能有Bug，需要有第三方桌面做备份）
- **快捷功能**　方便的调整显示宽度，DPI三档切换
- **通知解锁**  解锁OW的通知白名单限制，让第三方应用能够顺利发出通知，如QQ
- **后台守护**  后台应用尝试保活（OW3系列内存太小了不保证有很好的效果w）。
- **原生设置**  支持调用打开被隐藏了的原生设置，尝试性修复不完整的无线调试

[查看调优页实机截图](docs/assets/nextoppo-watch-tuning.png)

## 警告
任何对系统的修改都会有风险，如果一个按钮你不知道是什么意思，别乱按。

## 下载与安装

需要你已经获得了临时Root。（可以到网盘渠道下载TapRoot来获得）

在仓库的 **Releases** 下载主 APK，并且安装好**Magisk30.7**，用taproot获得root，然后在Magisk里面授予NextOPPOWatch这个软件root权限（可能按钮按不到，要调节DPI），然后应该就可以使用了。

你也可尝试网盘渠道[点击我下载](https://pan.quark.cn/s/838eb8c6a6b7?pwd=yWSy)

使用双桌面切换前，按[使用指南](docs/guide.md)准备原签名桌面 APK、伴生桥接和备用桌面（建议SquareLauncher），一个都不能少

[构建与签名](docs/guide.md#构建与-ci) · [GPL v3](LICENSE)
