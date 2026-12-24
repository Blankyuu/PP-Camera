# PP Camera

**Minecraft Java 版的客户端摄影模组。** 按一次快门留下照片，也可以在拍摄时保留深度，离开原来的世界后再选焦点。

Client-side photography for Minecraft Java Edition. Capture protected originals, browse a local album and refocus supported photographs in the darkroom.

**开发候选 · 0.3.0-alpha.5-Q4f-oss1**　Minecraft 1.21.1 · NeoForge 21.1.248 · Java 21

> 当前版本仍在审核。单人跨维度死亡后退出可能卡住，4K 短慢门可能取消。请用独立实例和临时世界测试，先备份图库。未发布稳定版。

[安装与使用](GUIDE.md) · [English quick start](GUIDE.en.md) · [从源码构建](BUILDING.md) · [贡献](CONTRIBUTING.md) · [更新记录](CHANGELOG.md) · [来源与许可](THIRD_PARTY.md)

## 怎么安装

这里提供 **Alpha 测试版源码**。GitHub 的 **Download ZIP** 下载的是工程文件，不能直接放进游戏。想试用这个版本，请先按[构建指南](BUILDING.md)用 JDK 21 构建，再从 `build/libs/` 取出 `pp_camera-0.3.0-alpha.5-Q4f-oss1.jar`。不要安装 `gradle-wrapper.jar`，它只负责构建。

## 第一张照片

1. 将一个匹配版本的 PP Camera 模组 JAR 放入客户端实例的 `mods` 目录，进入临时世界。无需服务端安装，无需 Dream Studio 或光影。
2. 按 F6 取景，按 F8 拍照。看到保存成功后，在取景器打开相册。
3. 选中原始 PNG，按 J 进入暗房。调整影调后另存一张，原片仍在 `screenshots/PP_Camera/`。

## 想在拍完后换焦点？

比如拍近处的花和远处的建筑，你可以先拍一张带深度的照片，再分别让花和建筑清晰，各存一张成片。**拍摄时就要用 P**，普通 F8 照片无法事后补深度。

先关光影，用第一人称、1080p、原生单张、0 EV 和保护 DNG，等保存队列清空。在取景器按 **P**，看到底片保存成功后，从相册选原始 PNG，按 **J → Z**，再点想对焦的位置。玻璃和树叶边缘可能失真。遇到无法拍摄的提示，请对照[完整拍摄条件和快捷键](GUIDE.md)。

## 能保留什么

| 拍摄方式 | 得到的内容 | 适用场景 |
|---|---|---|
| 普通单拍 | PNG 和默认保护 DNG | 随手拍、光影风景 |
| 无光影专业单张 | 满足条件时另存显示色与轴向深度 EXR | 事后换焦、模拟光圈 |
| 多帧曝光 | 拍摄期间采集并合成的画面 | 固定机位、表现运动轨迹 |

普通输入上限 1600 万像素，专业深度上限 400 万像素。DNG 来源于游戏显示画面，无法恢复已截断的场景高光。光影 HDR、真实物体运动矢量和拍后改变快门尚未开放。其他模组与光影组合需分别验证。

## 照片和故障排查

- **换电脑或换整合包**时，关闭游戏后复制整个 `screenshots/PP_Camera/`。只带走 PNG 可以看图，但可能无法重新对焦或恢复编辑配方。
- **按键无反应**时，在游戏按键设置里搜索 PP Camera，检查快捷键冲突。拍摄后请等到保存成功再退出。
- **反复加载资源**时可能出现内存占用增长。遇到卡住或丢片，请优先保护存档和图库，无需在重要世界里复现。
- [提交问题或建议](https://github.com/Blankyuu/PP-Camera/issues/new/choose)前请看[反馈指南](CONTRIBUTING.md)。请删掉日志中的用户名、路径、服务器地址和令牌，检查截图里的聊天与坐标。

## 作者与鸣谢

**paipai_paipai（派派 / paddy）** · [B站](https://space.bilibili.com/1378769696) · [GitHub](https://github.com/Blankyuu)

引路人 [moepus](https://github.com/MoePus/)。感谢 [Dream Studio](https://github.com/Min-Verstappen0530/Dream-Studio/releases) 开发者公开摄影采集与数字底片的实现，供早期技术研究。

## 许可

PP Camera 自有代码与资源采用 [GNU GPL 第 3 版](LICENSE)（GPL-3.0-only）。[署名与声明](NOTICE)。本项目为非官方社区作品，与 Mojang 或 Microsoft 无隶属关系。
