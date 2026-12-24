# 来源和第三方声明

[作者与鸣谢](NOTICE) · [PP Camera 许可](LICENSE)

PP Camera 自有代码和资源使用 SPDX 标识 GPL-3.0-only。许可允许使用、修改和商业利用。分发受其覆盖的衍生作品时，应按 GPLv3 保留相应声明、标注修改、提供许可及相应源码。私人修改无需仅因修改就公开。具体义务以[协议原文](https://www.gnu.org/licenses/gpl-3.0.html)为准。玩家照片不因使用本工具自动采用本项目的许可证。

## 早期摄影技术研究

感谢 [Dream Studio](https://github.com/Min-Verstappen0530/Dream-Studio/releases) 作者和贡献者。早期阅读了[固定版本](https://github.com/Min-Verstappen0530/Dream-Studio/tree/d381a22ed4b3aea62abc96260de61a43050fa0aa/dream-studio-1.21.1/src/main) 的 CameraClient、CameraEquipment、Capture、RawDng，研究采集与数字底片写入。已检查的早期成品和当前源码未发现直接复制证据。早期源码历史不完整，不能完全排除片段改写。

上游仓库根许可与 1.21.1 子项目的 LGPL-3.0-only 声明存在层级差异，另有 DISCLAIMER.md。本文仅记录研究来源。未附上游源码、模组资源或原生库。后续若发现复用，应单独核实对应文件的许可、声明保留及再分发条件。

## 构建与运行环境

| 组件 | 用途和范围 |
|---|---|
| [Gradle](https://github.com/gradle/gradle/tree/v9.2.1) 9.2.1 | 源码包附 Wrapper JAR 与脚本，保留上游声明，见 gradle-notices 下 Gradle 发行版的 LICENSE 和 NOTICE。构建工具不编入模组 |
| [ModDevGradle](https://github.com/neoforged/ModDevGradle) 2.0.146 | 构建插件，由 Gradle 获取 |
| [Minecraft](https://www.minecraft.net/eula) 1.21.1、[NeoForge](https://github.com/neoforged/NeoForge) 21.1.248 | 运行环境，未随源码或模组打包。各自使用上游条款 |
| [Gson](https://github.com/google/gson) 2.10.1 | 测试依赖，未随模组打包 |
| iterationRP Alpha 0.8.32 | 仅附一行摄影选项 INFO_1=1，未附光影包，不保证移除所有叠层 |

本项目未替 Minecraft、加载器、光影和其他外部项目重新授权。对外发布前还需复核适用的链接与分发条件。
