# 从源码构建 / Building PP Camera

JDK 21 · Gradle Wrapper 9.2.1 · Minecraft 1.21.1 · NeoForge 21.1.248

使用源码包根目录下的 Wrapper，无需单独安装 Gradle。全新机器首次构建需要联网获取 Wrapper、插件、Minecraft 开发依赖和构建产物。请自行遵守上游使用条款。已有完整缓存时使用离线命令。

## Windows PowerShell

```powershell
java -version
.\gradlew.bat build
```

请先安装 JDK 21，并将 JAVA_HOME 和 PATH 指向该版本。缓存齐全后可运行 `.\gradlew.bat --offline build`。

## Linux / macOS

```sh
chmod +x gradlew
./gradlew build
```

Set JAVA_HOME to JDK 21. A first build needs internet access. Use `./gradlew --offline build` once all dependencies are cached. The mod JAR is in `build/libs/`. Only the Windows offline build has been checked for this candidate.

## 验证和目录

- `build/libs/pp_camera-0.3.0-alpha.5-Q4f-oss1.jar` 是当前目标。用 JDK 的 jar tf 核对 META-INF 下的 neoforge.mods.toml、LICENSE 和 NOTICE。
- build 会调用 verifyPhoto。单独运行可用 `.\gradlew.bat --offline verifyPhoto`。项目用带断言的 Java 入口检查摄影、相册和存储逻辑，普通 test 任务可能显示 NO-SOURCE。离线通过不能证明实际游戏或光影兼容。
- src/main/java/pp/camera 下 Camera 和 Finder 负责拍摄，Photo 与 SaveService 负责原件，Album 和 Darkroom 负责浏览与编辑，AboutScreen 负责署名。语言资源位于 src/main/resources/assets/pp_camera/lang。测试入口为 src/test/java/pp/camera/Check.java。
- 版本号变更须同步 build.gradle 与 SaveService 的照片版本字段。提交前保持 zh_cn 与 en_us 键一致。不要把本地测试驱动或游戏文件打进 JAR。
- 发布前请在干净实例验证模组列表、关于页面、链接确认与取消、F8 保存、P 专业底片、J 和 Z 回读、退出、回退。使用临时世界，构建与游戏串行。
