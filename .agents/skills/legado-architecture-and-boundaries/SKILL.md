---
name: legado-architecture-and-boundaries
description: legado-with-MD3 的资料优先级、工作方式、Feature-first 过渡结构、目标依赖方向、Compose 屏幕约束（UDF/MVI、@Stable、无障碍）以及数据/设置/Koin 边界规范。在设计功能、迁移页面或修改数据/设置层前加载。
---

# Legado 架构、边界与 Compose 屏幕规范

## 1. 资料优先级
执行任务前按以下顺序建立上下文：
1. 用户本次目标、范围与验收条件。
2. `AGENTS.md` 中的仓库级约束。
3. 与任务匹配的 `.agents/skills/*/SKILL.md` 及其明确要求读取的 reference。
4. `docs/dev/` 中的专项设计或迁移计划。
5. 当前源码、测试、Gradle 配置和相邻实现（用于确认当前版本的真实 API 与行为）。
6. 外部资料只作为设计依据；涉及会变化的 Android、Kotlin、Compose 或库 API 时，以官方当前文档和本仓库版本为准。

文档与源码不一致时，先指出差异。不要为了让实现符合过期文档而静默改代码。

## 2. 工作方式
- 开始前说明假设、成功条件和不在范围内的内容。存在多种会显著改变结果的解释时，不静默选择。
- 优先做最小、可回滚、可独立验证的垂直切片；不得借任务重构无关代码。
- 修 bug 时先建立可复现测试或其他可观察证据；重构前后保持同一行为验证通过。
- 保留工作区中用户已有修改。只移除本次改动产生的无用代码和资源。
- 不为了“架构完整”创建空模块、单方法包装、无调用方抽象或通用 `Utils/Common` 容器。

## 3. 当前工程事实与 Feature-first 过渡结构
- 当前工程是 Android-first 渐进迁移仓库（非已完成 KMP 工程）：`:app`、`:modules:book`、`:modules:rhino`、`:baselineprofile`；`modules/web` 是独立 Vue 3 工程。
- `:app` 同时包含 Android UI、数据、领域、服务和大量遗留 View 代码；包目录只表达逻辑边界，尚无 Gradle 编译隔离。
- 新 UI 默认采用 Jetpack Compose、Material 3、Navigation 3、Koin、StateFlow/SharedFlow；阅读器渲染核心等成熟 View 代码可作为 Android 专业渲染岛保留。
- `domain/` 是迁移目标边界，当前仍存在 Android/JVM 类型渗透；不要把“目标纯净度”描述成已完成事实。长期目标见 `docs/dev/kmp-cmp-modernization.md`。
- 新 Compose-first Feature 和完成整页迁移的代码使用 `io.legado.app.feature.<name>`；目录、Gradle path、Kotlin package 分别采用 `feature/book-info`、`:feature:book-info`、`feature.bookinfo`。
- 在 `:app` 内先形成稳定 Feature 包，再提升为真实 `:feature:<name>` 模块；只有确有多宿主/多模块消费者时才拆 `api/impl`，只有确有跨平台价值时才改为 KMP/CMP source sets。
- Feature 内共置 Contract、ViewModel、Route、Screen 和私有 components/dialog/sheet/model；归属与迁移步骤见 `docs/dev/feature-first-structure.md`，现有业务 owner 见 `docs/dev/feature-catalog.md`。
- App host 聚合导航和 DI；Feature 不直接依赖其他 Feature 实现。领域、数据、平台能力不能为了目录整齐塞入 Feature UI 包。
- 旧 `ui/...` 是渐进迁移区，不做全量机械搬家；一个 Feature 的新 owner 建立后，禁止继续向旧包新增同职责文件。

### 目标依赖方向
```text
app host / composition root
        ↓
feature implementation → feature API
        ↓
domain / model / platform contracts
        ↓
data abstractions
        ↓
platform implementations (Android/JVM/iOS/...)
```
- 应用宿主负责组装 Feature 实现、DI、平台生命周期和导航运行时。
- Feature 之间通过稳定契约或导航 API 协作，不直接依赖其他 Feature 的实现。
- `commonMain` 只容纳经过依赖审计、能被至少一个非 Android 目标编译验证的代码；移动目录不等于完成跨平台迁移。
- Android `Context`、Room 实体/DAO、Service、Broadcast、Activity Result、Cronet、文件 URI、通知、媒体会话、成熟阅读器渲染和现有 Rhino 集成默认留在平台侧，通过窄接口进入共享层。
- 平台能力不可用时必须显式建模为 capability/unsupported，不得用静默空实现伪造跨平台支持。

## 4. Compose 屏幕约束
- 新屏幕使用 Compose；不要新增 XML/View Activity/Fragment。Activity 仅在遗留 `Intent`/result 兼容确有需要时作为薄宿主保留。
- Android Compose 新屏幕采用 UDF/MVI：`@Stable XxxUiState`、`XxxIntent`、`XxxEffect`；ViewModel 直接继承 `ViewModel`，私有 `MutableStateFlow` / `MutableSharedFlow(extraBufferCapacity = 16)`，对外只暴露只读 Flow，并由单一 `onIntent` 分发用户动作。共享 Feature 的状态宿主按 KMP skill 单独决策。
- Screen/Content 保持无业务逻辑、无 DAO/网络/存储直连；ViewModel 通过 Gateway/Repository/UseCase 访问业务能力。
- 所有 UiState 与 UI item 数据类标注 `@Stable`。Compose 渲染边界中的集合使用 `kotlinx.collections.immutable`；内部计算和数据层不机械替换集合类型。
- 导航、权限、文件选择和其他宿主动作通过回调或 Effect 处理。新目的地优先由 `MainActivity` 的 Navigation 3 图组装。
- 使用项目的 `AppScaffold`、主题、top bar、dialog/sheet、列表和设置组件。正确处理 edge-to-edge 与 predictive back。
- 所有交互控件必须具有稳定、可本地化的无障碍名称和可执行语义；动画文字隐藏时仍须保留名称，菜单关闭区域须说明用途，排序须暴露当前位置。修复无障碍问题时验证语义树与动作，并记录尚未完成的屏幕阅读器实测。

## 5. 数据与设置边界
- UI（包括 ViewModel）不得新增 DAO、`appDb.*Dao`、网络客户端或旧偏好 API 直连；历史债务由 `verifyConfigArchitecture` 的基线棘轮冻结并逐步下调。
- 普通设置 Gateway 通过 `update { current -> current.copy(...) }` 修改状态；关联字段在一次 `copy(...)` 中原子提交。不引入 `*SettingsUpdate` 分发类型或 `updateAll`。
- `ReadStyleMutation`、`ThemePackageSettingsGateway.applyAndAwait`、`ThemeStateTransaction`、`AppUiConfigurationGateway` 等专用 API 保持现有形态。
- Koin 中 Gateway 接口到 Repository 实现保持显式绑定；不要用构造函数绑定掩盖接口归属。普通 Repository/UseCase/ViewModel 可继续使用项目既有 `singleOf` / `viewModelOf` 约定。
- 新的共享领域契约不得暴露 `Context`、`File`、`Uri`、Room 类型、Android resource id 或 JVM-only stream；用领域值、`ByteArray`/抽象 source-sink、序列化模型或平台接口表达。
