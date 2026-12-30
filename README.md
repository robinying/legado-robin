# Legado Robin（阅读）

<p align="left">
  <a href="https://github.com/robinying/legado-robin">GitHub 仓库</a> ｜
  <a href="https://github.com/robinying/legado-robin/releases">版本发布</a> ｜
  <a href="docs/dev/project-risk-audit-and-source-compatibility.md">安全加固文档</a> ｜
  <a href="LICENSE">GPL-3.0 协议</a>
</p>

## 📖 介绍

**Legado Robin** 是基于 [gedoor/legado](https://github.com/gedoor/legado) 与 [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) 独立维护演进的 Material Design 3 风格开源阅读器。

本项目在延续 Jetpack Compose / Material Design 3 现代化界面与多风格 UI 体验的基础上，重点强化了**隐私零遥测、全链路书源安全隔离、依赖自控与独立构建发布**能力。

---

## ✨ 独立分支特性

* **包名独立共存：** Android `applicationId` 为 `io.legado.robin`（代码 `namespace` 保持 `io.legado.app`），可与原版阅读及其他分支同机共存，数据完全隔离。
* **零遥测与纯本地隐私：** 彻底移除 Google Firebase（Analytics / Performance / `google-services.json`）及一切第三方统计上报 SDK。
* **全链路安全加固（高书源兼容）：**
  * Rhino 书源 JS 沙箱白名单收敛与 `Jsoup.connect` SSRF 防护；
  * 按源关联域隔离的 `ScopedCookieStore`，防止跨源 Cookie 窃取；
  * 本地 WebService 默认启用 Bearer / HttpOnly Cookie 令牌鉴权并收紧 CORS；
  * WebDAV 同步与版本更新强制严格 TLS 校验（`strictOkHttpClient`）；
  * 本地 WebDAV 密码等凭据通过 Android Keystore（`SecretCredentialCipher`）加密存储，且禁止敏感凭据落明文。
  * 详见 [项目风险审计与书源兼容方案](docs/dev/project-risk-audit-and-source-compatibility.md)。
* **UI 依赖仓库内联：** `modules/miuix`、`modules/coui`、`modules/mochi` 三个 UI 库源码均已内联进主仓（无外部 Git 子模块），防止上游断链。
* **双产品线构建：** 同时支持 `core`（基础轻量版）与 `comic`（内置本地漫画翻译引擎增强版）双包发布。
* **现代阅读体验：** Material Design 3 界面、预测性返回与共享元素动画、时间轴/章节维度阅读统计、平板端布局优化、漫画/有声书/视频阅读、书籍备注与手柄翻页。

---

## 🛠️ 核心功能

1. **多格式支持：** 支持本地 TXT、EPUB 等格式阅读，智能扫描本地文件。
2. **高度自定义：** 切换字体、背景、行距、段距、加粗、简繁转换及多套主题引擎。
3. **净化替换：** 支持正则与规则净化替换正文内容。
4. **翻页模式：** 覆盖、仿真、滑动、滚动等多种模式随心切换。
5. **完全开源：** 无广告、无统计上报，遵循 GNU GPL-3.0 协议。

---

## 🏗️ 从源码构建

所有 UI 库源码已内联在 `modules/miuix`、`modules/coui`、`modules/mochi` 中，**无需**执行 `git submodule update --init`。

环境要求：**JDK 21**、**Python 3.11+**，在 `local.properties` 配置 `sdk.dir`（或设置 `ANDROID_HOME`），并安装 Android SDK 36 / 37.x 平台。

### 1. 构建内联 UI 产物（COUI / Mochi）

```shell
python3 scripts/prepare-ui-forks.py
```

如果 JDK 或 Gradle 用户目录不在默认位置，可显式指定且无需修改全局环境：

```shell
python3 scripts/prepare-ui-forks.py --java-home '<JDK 目录>' --gradle-user-home '<Gradle 用户目录>'
```

该脚本会将内联的 `coui`、`mochi` 发布到本项目 `build/ui-forks/maven` 目录；`miuix` 则直接通过 `settings.gradle` 中的 `includeBuild` 参与源码编译。

### 2. 编译、验证与打包

```shell
# 快速编译（建议在 4 GiB 堆内存环境下顺序执行）
./gradlew :app:compileAppCoreDebugKotlin --no-configuration-cache
./gradlew :app:compileAppComicDebugKotlin --no-configuration-cache

# 架构边界检查、Lint 与单元测试
./gradlew verifyConfigArchitecture lintAppCoreDebug testAppCoreDebugUnitTest --no-configuration-cache

# Release 打包（支持 core 基础版 / comic 漫画增强版）
./gradlew assembleAppCoreRelease --no-configuration-cache
./gradlew assembleAppComicRelease --no-configuration-cache
```

> 本地签名可在 `~/.gradle/gradle.properties` 中配置 `RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`；CI 发布流水线自动读取同名 GitHub Actions Secrets（`SIGNING_KEY`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`）。

---

## 📦 版本发布与反馈

* **版本下载：** [GitHub Releases](https://github.com/robinying/legado-robin/releases)
* **问题反馈：** [GitHub Issues](https://github.com/robinying/legado-robin/issues)

---

## ❤️ 致谢

本项目基于并致谢以下优秀开源项目：

* [gedoor/legado](https://github.com/gedoor/legado)（开源阅读原项目）
* [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3)（Material Design 3 重构上游）
* [Luoyacheng/legado](https://github.com/Luoyacheng/legado)（扩展功能参考）
* [rimvoid/legado](https://github.com/rimvoid/legado)（扩展功能参考）
* [ItosEO/COUI-Kit](https://github.com/ItosEO/COUI-Kit)（Compose ColorOS 风格 UI 库）
* [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)（Compose HyperOS 风格 UI 库）
* [feice11/mochi-compose](https://github.com/feice11/mochi-compose)（Jetpack Compose 组件库）
* [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Liquid Glass 特效库）
* [komikku-app/komikku](https://github.com/komikku-app/komikku)（界面灵感与漫画实现参考）
* [FoedusProgramme/Gramophone](https://github.com/FoedusProgramme/Gramophone)（界面灵感参考）
* [jordond/MaterialKolor](https://github.com/jordond/MaterialKolor)（Jetpack Compose 动态取色实现）
* [Calvin-LL/Reorderable](https://github.com/Calvin-LL/Reorderable)（Jetpack Compose 拖动排序实现）

---

## 📄 开源协议

本项目遵循 **[GNU General Public License v3.0](LICENSE)** 开源协议，沿用上游版权声明并公开全部修改后的源代码。

---

## ⚠️ 用户协议与免责声明

> **【特别提示】**
> 在下载、安装或使用本软件前，请您务必仔细阅读并充分理解本协议及免责声明的全部内容。您一旦下载、安装或使用本软件，即视为已阅读、理解并同意接受本声明的全部内容。

### 一、软件性质说明

1. 本软件是一款用户可配置的本地化网页内容浏览工具，提供网页访问、内容解析、文本提取、阅读排版与数据管理等技术功能。
2. 本软件默认状态下不预置、不内置、不提供任何第三方网站内容、数据资源或解析规则。
3. 本软件开发者不提供任何内容运营、内容存储、内容发布或内容传播服务。
4. 用户可基于自身需求，自行配置或导入第三方规则，以实现对公开网页内容的个性化浏览与处理。

### 二、用户行为与规则说明

1. 用户可自行创建、编辑、导入或使用第三方分享的解析规则（以下简称"规则"）。
2. 相关规则仅用于定义网页内容的获取、提取与显示方式，其来源、合法性、准确性与适用性均由用户自行判断并承担责任。
3. 用户使用规则访问第三方网站时，相关网络请求由用户设备直接向目标网站发起并接收数据。本软件仅提供本地解析与展示能力，不对第三方网站内容进行修改、编辑或再分发。
4. 用户应遵守所在地法律法规、网络安全要求以及相关网站的服务协议与版权规范，不得利用本软件从事侵犯知识产权、非法传播、未授权数据获取、破坏网络服务或其他违法违规行为。

### 三、第三方内容与社区说明

1. 任何由第三方建立或维护的规则分享平台、论坛、交流群组、网站或其他社区，均属于独立运营的第三方平台，与本软件开发者无隶属关系。
2. 开发者不参与第三方规则、内容或社区的制作、发布、运营、维护与传播行为，亦不对相关内容承担主动审查义务。
3. 用户因使用第三方规则或访问第三方网站而产生的风险，包括但不限于版权纠纷、数据安全风险、网络访问风险或其他法律风险，应由相关行为主体依法承担相应责任。

### 四、隐私与数据说明

1. 本软件主要功能运行于用户本地设备，不设立用于提供网页内容服务的自有内容服务器。
2. 本软件不会主动收集、上传或存储用户的阅读内容、规则列表、浏览记录或其他个人隐私数据。
3. 本软件未集成 Firebase 等第三方统计或崩溃上报 SDK，不会向第三方平台上传设备信息或日志。
4. 部分网络、存储或同步权限，仅用于实现用户主动启用的本地备份、WebDAV 同步或跨设备数据同步等功能。

### 五、知识产权保护

1. 开发者尊重并保护知识产权权利人的合法权益，并反对任何侵犯著作权、商标权或其他合法权益的行为。
2. 用户应确保其使用本软件获取、处理或访问相关内容的行为符合适用法律法规及权利要求。
3. 若权利人认为某些第三方规则存在涉嫌侵权情形，可依法向相关内容实际托管方主张权利。
4. 权利人亦可向开发者提交包含身份证明、权属证明、具体规则信息及相关说明的有效通知。开发者将在合理技术能力范围内，对涉嫌违规规则采取必要处理措施。

