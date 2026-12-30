---
name: legado-migration-and-release-gates
description: legado-with-MD3 的 KMP/CMP 迁移纪律、代码生成规范、重构审查门禁、完整构建/发布命令集（JDK 21、core/comic 双包、noR8、modules/web）以及依赖/发布硬约束（jsoup、Hutool、Rhino、Ktor）。在执行迁移、代码生成、构建发布或 PR 交付前加载。
---

# Legado 迁移纪律、审查门禁与构建发布约束

## 1. KMP/CMP 迁移纪律
- 先写行为/契约测试和依赖清单，再移动代码；一个 PR 只完成一个可说明的边界变化。
- 优先抽取稳定模型、纯函数、规则解析契约和 UseCase；网络、数据库、JS 引擎、服务、阅读器渲染最后通过平台适配器处理。
- `expect/actual` 只用于真正的平台原语。可用普通接口 + DI 表达的能力，不使用 `expect/actual`。
- 平台实现由 Koin 和应用 composition root 组装。
- 不因 KMP 目标同时替换数据库、网络、DI、导航和 UI 框架。每次只改变一个主要风险维度。
- Feature `api/impl` 只有形成真实 Gradle 边界并存在跨 Feature/宿主调用时才创建，不能只建同名文件夹。
- 首个非 Android 目标是架构证明，不承诺功能齐平；目标顺序由 capability matrix 和产品需求决定。

## 2. 代码生成规范
- 生成器用于编码已稳定的约定，不用于发明架构。至少有两个手工迁移且通过审查的同类样本后，才能固化模板。
- 脚手架必须可预览或 dry-run、拒绝覆盖已有文件、输出最小文件集，并在已有 Feature 上采用追加/AST 感知修改，禁止覆盖 route graph 或 DI 文件。
- 生成的可提交源码仍接受普通代码审查；真正的编译期生成物放入 `build/generated`，不得手工编辑或提交。
- 模板和生成器变更必须有 fixture/snapshot 或编译验证，并与 convention plugin 的模块类型保持一致。

## 3. 重构审查门禁
每个迁移 PR 至少回答：
1. 行为基线是什么，哪些测试或手工路径证明没有回退？
2. 依赖边界净变化是什么，是否减少了 Android/JVM 泄漏或历史基线？
3. 新模块/接口是否有真实调用方，能否用更小改动完成？
4. Android 实现与共享契约的错误、线程、取消、序列化语义是否一致？
5. 做了哪些验证，哪些真机、性能、外部服务或其他平台行为尚未验证？
6. CI 是否执行了受影响的共享测试、目标编译或 adapter contract test？

减少历史违规时必须同步下调对应 baseline；门禁不接受“先放宽基线再迁移”。

## 4. 完整构建与验证命令（JDK 21）
```bash
# Kotlin/Compose 快速编译（core = 基础包，comic = 含本地推理的漫画增强版）
./gradlew :app:compileAppCoreDebugKotlin
./gradlew :app:compileAppComicDebugKotlin

# 当前主验证集
./gradlew testAppCoreDebugUnitTest testAppComicDebugUnitTest lintAppCoreDebug lintAppComicDebug verifyConfigArchitecture assembleAppCoreDebug assembleAppComicDebug --continue --no-configuration-cache

# 资源、Manifest、生成绑定或打包变化
./gradlew :app:assembleAppCoreDebug

# Release / R8 与排障变体
./gradlew assembleAppCoreRelease
./gradlew assembleAppCoreNoR8
./gradlew assembleAppComicRelease

# Web 前端
pnpm --dir modules/web build
```
- KMP 任务名在模块实际创建后才存在；不要假装运行尚未定义的 `commonTest`、目标编译或 API 检查任务。新增模块时把真实任务加入 CI，并在交付中列出准确命令。
- 所有文本改动至少运行 `git diff --check`。构建通过不替代架构边界、行为和真机性能复核。

## 5. 重要项目与发布约束
- **jsoup**：不升级到 `1.16.2` 以上；新版行为会影响 `AnalyzeByJSoup.kt` 与 JsoupXpath。
- **Hutool（固定 5.8.22 勿升级）**：应用代码仅两处依赖：① 作为书源 JS 运行时加密库保留在 classpath（书源直接调用 `Packages.cn.hutool.*`）；② `help/crypto/CryptoUtils.kt` 的 base64 **解码**统一走 `cn.hutool.core.codec.Base64.decode`（兼容缺 `=` 填充的宽松输入，Kotlin 严格填充会导致部分书源取章名/正文回归）。内部加密主体仍用 JCA 与 `help/crypto`，KMP 抽取时再以能力契约替换 JVM API。
- **包名隔离**：代码 namespace 为 `io.legado.app`，Android `applicationId` 为 `io.legado.robin`，严禁混用。
- **无 Firebase 与内联 UI**：本项目已彻底移除 `google-services` / Firebase，且 `modules/miuix`、`modules/coui`、`modules/mochi` 已内联进主仓（无外部子模块）。
- **SDK 与 R8**：minSdk 26、target/compile SDK 37；Release 启用 R8 与资源压缩，`noR8` 变体用于排障。
- **高风险平台能力**：Rhino 书源/RSS/TTS 规则、Android 服务、Web 服务和阅读器渲染迁移前必须建立兼容测试或 capability 边界。
- **Web 联调**：`modules/web` 必须连接应用内 Ktor WebService；开发环境通过 `VITE_API` 指向设备服务地址。
- **`core` + `comic` 双包发布**：`core` 为基础包，`comic` 为带本地漫画引擎增强版；两者同一 Release、同签名、同 `versionCode`。APK 附件名必须带 `core`/`comic` 标记，应用内更新按 `AppProduct` 仅匹配本产品包，R8 mapping 按产品分别上传。不再为减体积替换推理栈或引入扩展包路线（详见 `docs/dev/manga-engine-extension-plan.md` §5.1）。

## 6. 交付说明
最终说明必须包含：修改的职责范围、关键设计取舍、实际运行的验证与结果、未验证风险。不要把“已生成代码”或“已移动文件”当作完成标准。
