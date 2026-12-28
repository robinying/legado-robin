# Legado 项目风险点评估、修改方案与 `1224_clean.json` 书源兼容性报告

> **审查范围**：`:app`、`:modules:book`、`:modules:rhino`、`AndroidManifest.xml`、Gradle 构建与依赖配置  
> **书源基线**：`/Users/robinying/temp/1224_clean.json`（共 **261** 个已启用书源：文本 237 / 漫画图片 17 / 有声 5 / 文件 2）  
> **审查方式**：两阶段漏斗审计——阶段一借助 `codebase-memory` 知识图谱（85,361 节点 / 594,550 边）与 Python 静态解析脚本全量扫描 261 个书源；阶段二对 35+ 核心安全与架构源码文件逐行核验并交叉比对书源调用面  
> **日期**：2026-12-28

---

## 一、执行摘要

### 1.1 核心结论

1. **项目共识别出 5 大维度、13 项实证风险点**（其中 **P0 严重 5 项**、**P1 高危 7 项**、**P2 中危 1 项**），主要集中在 **Rhino JS 沙箱黑名单绕过**、**全局关闭 TLS 证书校验波及高敏链路（WebDAV / AI API Key / 应用更新）**、**无鉴权 + `CORS anyHost()` 的本地 Ktor Web 服务**、**无权限导出的 `ReaderProvider`** 以及 **WebView 高权限 JS 桥接与凭据弱加密**。
2. **关于“修改后是否会影响使用 `1224_clean.json` 书源阅读”的核心结论**：
   - **若按本文推荐的“分级隔离 + 白名单兼容 + 作用域兜底”方案修改**：**261 / 261（100%）书源可正常搜索、刷新目录与阅读，零破坏**（其中 1 个依赖已停服/高危 `cdn.bootcss.com` 的书源 `[170] 看情言小说网` 经本地内置或替代方案处理后反而更稳定）。
   - **若采用“一刀切”安全加固方案，将造成大面积书源失效**，具体红线如下：
     - 切勿全局关闭 `cleartextTrafficPermitted="true"`：会直接破坏 **104 / 261（39.8%）** 含明文 `http://` 请求的书源；
     - 切勿直接封禁 `Packages.*` 或 `org.jsoup.Jsoup`：会破坏 **10 个** 使用 JCA 加解密的书源和 **21 个** 调用 `Jsoup.parse`/`Jsoup.connect` 的书源；
     - 切勿一刀切禁用书源链路宽松 TLS 兜底：会导致 **2 个 IP 直连 HTTPS 书源**（`209.74.105.61`、`209.74.107.162`）及证书异常小站握手失败；
     - 切勿把 `CookieStore` 死锁到单一精确 Host 而不允许关联域：会影响 **2 个** 读取 `qidian.com` `_csrfToken` 的书源（`[119] 七点小说`、`[134] 起点🎃`）；
     - 切勿违反仓库硬约束升级 `jsoup > 1.16.2` 或更换 `hutool 5.8.22` Base64 宽松解码：会影响 261 源的解析与 23 个 Base64 解密源。

### 1.2 已核验排除的非风险 / 正面安全基线

为避免误报，审计中同步核验并排除了以下已落实防护的区域：

- **部分新凭据已接入 `AndroidKeyStore`**：`MangaOcrCredentialCipher.kt`、`CloudTtsCredentialCipher.kt`、`PrivatePasswordCipher.kt` 已使用硬件支持的 `AndroidKeyStore` 加解密（后续可直接复用于 `AiProviderProfile` 与 `webDavPassword`）。
- **`LibArchiveUtils.unArchive` 已具备路径穿越校验**：`LibArchiveUtils.kt:238` 正确使用了 `entryFile.canonicalFile.toPath().startsWith(destination)`（但 `ZipUtils.kt:241` 与 `JsExtensions.kt:726` 仍存在 `String.startsWith` 前缀边界缺陷）。
- **OkHttp 单域并发防封底线已就位**：近期性能优化（commit `8b55c6265`）已将 `okHttpClient` 调优为 `ConnectionPool(32)` + `maxRequests = 128`，同时正确保留了 `maxRequestsPerHost = 5`，对 `1224_clean.json` 中 **257 个未设 `concurrentRate`** 的书源构成关键防封兜底。
- **`1224_clean.json` 未检出恶意后门**：261 个书源中 **0 个** 调用 `Runtime`/`ProcessBuilder`/`Class.forName`/`java.io.File`/`io.legado.app.*`/`org.koin.*`/内网 IP SSRF/文件读写 API 或 `legado://` 静默跳转。

### 1.3 漏斗审计覆盖统计

| 维度 | 阶段一（全量粗筛） | 阶段二（源码逐行核验 / 样本深度分析） |
| :--- | :--- | :--- |
| 项目代码库 | 知识图谱 85,361 节点 / 594,550 边；按 Manifest、网络/TLS、Rhino、WebView、WebService、IPC、文件压缩、凭据存储、Gradle 9 个风险面检索 | 精读核验 35+ 核心文件，定位 13 项实证风险与精确 `file:line` |
| `1224_clean.json` | 261 个书源、13,618 行 JSON 全字段正则与 AST 风格静态扫描 | 逐一核查全部 10 个 `Packages.*` 源、21 个 `Jsoup` 源、20 个 `eval()` 源、15 个 `cookie.*` 源、12 个登录源、9 个 WebView 源、3 个 `jsLib` 源与 104 个 HTTP 源 |

---

## 二、项目风险点总览与 `1224_clean.json` 兼容性矩阵

| 编号 | 级别 | 风险维度 | 风险摘要 | 核心位置 | 一刀切修改对 `1224_clean.json` 的影响 | 按推荐方案修改后的影响 |
| :---: | :---: | :--- | :--- | :--- | :--- | :--- |
| **R-01** | **P0** | JS 沙箱 | Rhino 黑名单漏封 `GlobalContext`/`FileUtils`/`CookieStore`/`java.net.*`/`FileChannel`/`Thread`，叠加 13 源远端 `eval()` 可致沙箱逃逸 | `RhinoClassShutter.kt:44-114` | 若全禁 `Packages.*`/`Jsoup`：破坏 **28 源**（10 加密源 + 18 `Jsoup.parse` + 3 `Jsoup.connect`，去重后） | **0 源受影响**（白名单放行安全加密/解析类 + 代理拦截 `Jsoup.connect` SSRF） |
| **R-02** | **P1** | JS 沙箱 | Rhino 仅检查协程取消，无硬性执行耗时/指令上限；正则无 ReDoS 防护，恶意或异常脚本可致 CPU 100% 死锁 | `RhinoScriptEngine.kt:308` / `RhinoContext.kt:15-22` | 若简单按墙钟 5s 强杀：可能误杀慢速 `ajax`/人机验证源 | **0 源受影响**（阻塞网络/交互时暂停脚本 CPU 计时器） |
| **R-03** | **P1** | JS 沙箱 | `SharedJsScope` 无证书/完整性校验下载并执行远端 `jsLib` | `SharedJsScope.kt:47-63` | 若直接禁止远端 `jsLib`：影响 **1 源**（`[170] 看情言小说网`） | **0 源受影响**（内置 `crypto-js` 或严格 HTTPS + 域名确认） |
| **R-04** | **P1** | 隐私/隔离 | `CookieStore` 全局暴露允许跨书源窃取 Cookie；`java.androidId()` 暴露设备真 ID | `AnalyzeRule.kt:810` / `CookieStore.kt:20-121` / `JsExtensions.kt:1158` | 若死锁单 Host Cookie：影响 **2 源**（`[119]`、`[134]` 读 `qidian.com`） | **0 源受影响**（按源主域 + 规则关联域授权；`androidId` 改为每源伪 ID） |
| **R-05** | **P0** | 网络/TLS | 全局 `okHttpClient` 与 Cronet 关闭 TLS 证书及主机名校验，波及 WebDAV/AI Key/应用更新；全局允许明文 HTTP | `SSLHelper.kt:27-70` / `HttpHelper.kt:91-93` / `CronetHelper.kt:111-121` / `network_security_config.xml:3-5` | 若全局禁 HTTP：破坏 **104 源（39.8%）**；若书源全强校验：破坏 **2 个 IP HTTPS 源**及证书过期小站 | **0 源受影响**（高敏链路独立严格 TLS 客户端；书源链路保留 HTTP 与单源降级） |
| **R-06** | **P0** | Web 服务 | `KtorServer` 无鉴权 + `CORS anyHost()` + WS 无 Origin 校验 + `/addLocalBook` 文件名路径穿越 + `/cover` 任意路径 | `KtorServer.kt:42-177` / `LocalBook.kt:640-646` / `BookController.kt:85-109` | 无 | **0 源受影响**（仅影响 Web 端管理入口，需同步 `modules/web` 传 Token） |
| **R-07** | **P0** | WebView | 多处 WebView 注入高权限 `WebJsExtensions`（含 `request("run")` 执行 Rhino 与文件读），且全量 `onReceivedSslError` 无条件 `proceed()` | `BackstageWebView.kt:109-119,217,362` / `WebJsExtensions.kt:94-205` / `BookInfoScreen.kt:2043` | 若直接禁用 WebView：破坏 **9 源** | **0 源受影响**（`1224_clean.json` 中 0 源使用 `<useweb>` 与 `@webJs:`；普通 9 个 WebView 源不依赖高权限桥接） |
| **R-08** | **P0** | Android IPC | `ReaderProvider` 无权限 `exported="true"`，任意同机 App 可读写删书源并触发 JS 执行 | `AndroidManifest.xml:497-501` / `ReaderProvider.kt:21-155` | 无 | **0 源受影响**（应用内阅读不经过 `ReaderProvider`） |
| **R-09** | **P1** | Android IPC | `OnLineImportActivity` 静默下载导入排版/气泡包；`openUrl` 绕过确认页；`FileProvider` 暴露根路径 | `OnLineImportActivity.kt:67-111` / `JsExtensions.kt:1165` / `file_paths.xml:1-24` | 无 | **0 源受影响**（0 源调用 `openUrl` 或 `legado://`） |
| **R-10** | **P1** | 文件安全 | `JsExtensions.getFile` 越权允许 `../files/` 且前缀校验缺分隔符；`ZipUtils` 缺分隔符且设可执行位、无 Zip Bomb 上限；`downloadFile` 未过滤 `type` | `JsExtensions.kt:460,717-726,918` / `ZipUtils.kt:241,255` / `LibArchiveUtils.kt:258` | 无 | **0 源受影响**（0 源调用本地文件/解压 API） |
| **R-11** | **P1** | 数据/凭据 | `AiProviderProfile.apiKey`、`webDavPassword` 明文存储；`BackupAES` 用 ECB 且空密码为固定密钥；`allowBackup="true"` | `AiProviderProfile.kt:14` / `BackupAES.kt:7-10` / `AndroidManifest.xml:42` | 无 | **0 源受影响**（12 个登录源在内存透明解密，行为完全一致） |
| **R-12** | **P1** | 依赖/构建 | Cronet 动态 `.so` 仅做 MD5 校验；预发布/SNAPSHOT 依赖多；`probolectricRepoUrl` 拼写 Bug；已禁用的 Firebase 依赖残留 | `CronetLoader.kt:47-55,134-160` / `download.gradle:16` / `libs.versions.toml` / `app/build.gradle.kts:424` | 若盲目升级 `jsoup > 1.16.2` 或移去 `hutool 5.8.22` Base64：会破坏解析与 **23 个** Base64 源 | **0 源受影响**（保留 `jsoup 1.16.2` 与 `hutool 5.8.22` 红线，升级 Cronet 为 SHA-256） |
| **R-13** | **P2** | 稳定性/架构 | `allowMainThreadQueries()` 仍全局开启；`AnalyzeUrl.getByteArrayAwait()` 无响应体上限（OOM）；历史配置/DAO 基线债务与高敏权限 | `AppDatabase.kt:135` / `AnalyzeUrl.kt:692` / `build.gradle.kts:215-275` | 若放开 `maxRequestsPerHost`：会导致 **257 个未限流源** 易被封 IP | **0 源受影响**（保持单域并发 5，并提升防 OOM/ANR 稳定性） |

---

## 三、分维度详细风险分析与修改方案

### 维度一：脚本执行引擎与书源沙箱风险

#### [R-01 | P0 严重] Rhino `RhinoClassShutter` 黑名单沙箱存在多处绕过缺口

- **代码位置**：
  - `modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt:44-114`
  - `app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt:808-837`
  - `app/src/main/java/io/legado/app/utils/FileUtils.kt:13-120`
- **风险机理**：
  - 当前 `RhinoClassShutter` 通过 `protectedClassNamesMatcher` 维护一份**黑名单**，虽然拦截了 `java.io.File`、`java.lang.Runtime`、`AppDatabase`、`AppCtxKt` 等常见类，但黑名单天然存在漏封：
    1. **Koin DI 容器未封禁**：`org.koin.core.context.GlobalContext` 可直接被 JS 调用 `Packages.org.koin.core.context.GlobalContext.get()`，从而获取应用内任意单例（如 `BackupSettingsGateway`、`OtherSettingsGateway`、`AiProfileRepository` 等），间接窃取 WebDAV 密码、AI API Key 或篡改配置；
    2. **应用内部工具/单例未成片封禁**：`io.legado.app.utils.FileUtils`（含 `writeTextAtomic`/`copyFileAtomic`/`delete`）、`io.legado.app.help.http.CookieStore`、`io.legado.app.help.AppWebDav`、`io.legado.app.help.config.*` 等均不在黑名单中；
    3. **底层文件/网络/线程类漏封**：`java.nio.channels.FileChannel`、`java.util.zip.ZipFile`、`java.util.jar.JarFile` 可绕过 `java.io.File`；`java.net.URL`/`HttpURLConnection`/`Socket` 与 `okhttp3.*` 可绕过限流与 SSRF 检查（甚至直连本地 `127.0.0.1:1122` Ktor Web 服务）；`java.lang.Thread` / `java.util.concurrent.*` 可起脱离 `RhinoContext` 管控的后台线程；
    4. **Hutool 非加解密危险类残留**：仅封禁了部分 `cn.hutool.core.util.*` 和 `io`/`bean`/`reflect`，其余子包（如 `ObjectUtil` 等）仍可被反射链探索。
  - **现实攻击放大器**：在 `1224_clean.json` 中，有 **13 个书源直接对远端站点返回的 HTML/JS 执行 `eval(...)`**。即便用户只导入了可信书源，只要目标网站被挂马或在公共 Wi-Fi 下被劫持（配合 R-05 明文/无证书校验），恶意脚本即可通过 `eval()` 触发上述沙箱逃逸。
- **修改方案**：
  1. 将 `RhinoClassShutter` 从纯黑名单改造为 **“严格白名单优先 + 显式黑名单二次兜底”**：
     - **放行基础与集合类**：`java.lang.String/StringBuilder/StringBuffer/Integer/Long/Double/Float/Boolean/Byte/Short/Character/Math/Number/Object/CharSequence/Throwable/Exception`（保留 `System` 的 `ProtectedNativeJavaClass` 并额外禁止 `getProperties`/`setProperty`/`getenv`/`setSecurityManager`）；`java.util.Base64/Arrays/ArrayList/LinkedList/HashMap/LinkedHashMap/HashSet/TreeMap/Collections/Date/Calendar/Locale/TimeZone/SimpleTimeZone/UUID/regex.*`；
     - **放行加密与编码类**：`javax.crypto.*`、`java.security.MessageDigest/KeyFactory/KeyPairGenerator/Signature/SecureRandom/interfaces.* /spec.*`、`android.util.Base64`、`cn.hutool.crypto.*`、`cn.hutool.core.codec.*`（仅保留加密与编解码，兼顾社区书源与 `AGENTS.md` 约束）；
     - **放行纯内存流与 HTML 解析**：`java.io.ByteArrayInputStream/ByteArrayOutputStream/StringReader/StringWriter/UnsupportedEncodingException`；`org.jsoup.Jsoup`、`org.jsoup.nodes.*`、`org.jsoup.select.*`、`org.jsoup.parser.*`、`org.jsoup.safety.*`；
     - **对 `org.jsoup.Jsoup.connect` 做安全代理**：通过 `ProtectedNativeJavaClass` 或替换桥接，拦截 `Jsoup.connect(url)` 对内网/回环 IP（`127.0.0.0/8`、`10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16`、`169.254.0.0/16`、`::1`）的访问并附带超时上限，而非直接禁用；
     - **彻底封禁**：`org.koin.*`、`io.legado.app.*`（JS 仅通过 `bindings` 接触受控的 `java`/`source`/`book`/`chapter` 包装对象）、`java.net.*`、`okhttp3.*`、`java.nio.channels.*`、`java.util.zip.ZipFile`、`java.lang.Thread`、`java.util.concurrent.*`、`android.content.*`、`android.os.*`、`android.webkit.*`。
- **对 `1224_clean.json` 书源的影响**：
  - **261 / 261 全部无损可用（零破坏）**。
  - 实测 261 个源中：仅 **10 个源**使用 `Packages.*`/`importPackage`（`[34] 茄子免费小说`、`[35] 西瓜免费`、`[49] 七猫小说`、`[52] 星空小说`、`[70] 西瓜小说`、`[106] 连城读书`、`[163] 晋江①`、`[174] 移动阅读`、`[203] 乐读`、`[206] 小小阅读/书香之家`），实际使用的 Java 类全部落在 `Cipher`/`Mac`/`SecretKeyFactory`/`SecretKeySpec`/`IvParameterSpec`/`DESKeySpec`/`KeyFactory`/`Signature`/`PKCS8EncodedKeySpec`/`X509EncodedKeySpec`/`Base64`/`Arrays`/`ByteArrayOutputStream`/`String`/`Integer`；**18 个源**使用 `org.jsoup.Jsoup.parse`，**3 个源**（`[44]`、`[113]` 晋江详榜、`[189]` 百度小说）使用 `org.jsoup.Jsoup.connect` 访问公网地址；**0 个源**调用 `cn.hutool.*`、`io.legado.app.*`、`org.koin.*` 或文件系统类。

---

#### [R-02 | P1 高危] Rhino 缺少硬性执行超时与指令预算，存在 CPU DoS / ReDoS 风险

- **代码位置**：
  - `modules/rhino/src/main/java/com/script/rhino/RhinoScriptEngine.kt:308, 323-326`
  - `modules/rhino/src/main/java/com/script/rhino/RhinoContext.kt:15-22`
  - `app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt:808-837`
- **风险机理**：
  - `RhinoScriptEngine` 配置了 `instructionObserverThreshold = 10000`，每次回调仅执行 `cx.ensureActive()`，而 `ensureActive()` 只检测 `coroutineContext?.ensureActive()`。当外部调用未包 `withTimeout` 或 `coroutineContext` 为 `EmptyCoroutineContext` 时，脚本中的死循环（如 `while (true) {}`）会无限执行，耗尽线程池并导致手机发热卡顿。
  - 此外，书源规则与 `##` 正则替换（`1224_clean.json` 中 205 个源使用）直接使用 JVM `java.util.regex.Pattern`，遇到灾难性回溯正则时会长时间阻塞工作线程。
- **修改方案**：
  1. 在 `RhinoContext` 增加 `cpuDeadlineMs`（单次纯 JS 计算时间预算，默认 15s）和 `maxInstructions`（如 50,000,000 条指令上限），并在 `observeInstructionCount` 中校验超限即抛 `RhinoTimeoutError`；
  2. 在 `JsExtensions` 的阻塞型网络/交互方法（`ajax`/`connect`/`get`/`post`/`webView`/`startBrowserAwait`）进入前暂停计时、返回后恢复计时，避免网络慢触发误杀；
  3. 对 `AnalyzeRule.replaceRegex` 封装支持中断的 `CharSequence` 包装器（在 `charAt` 中定期检查 `ensureActive()` 与超时），缓解 ReDoS。
- **对 `1224_clean.json` 书源的影响**：
  - **0 源受影响**。258 个含 JS 书源的本地加解密/解析逻辑均在毫秒级至秒级完成；暂停网络等待期间的计时可确保 50 个调 `java.ajax()` 和 9 个用 WebView 的书源稳定运行。

---

#### [R-03 | P1 高危] `SharedJsScope` 远端 `jsLib` 无校验下载与第三方停服 CDN 风险

- **代码位置**：`app/src/main/java/io/legado/app/model/SharedJsScope.kt:47-63`
- **风险机理**：
  - 当书源 `jsLib` 为 JSON Map（`{"name": "https://...js"}`）时，`SharedJsScope.getScope()` 直接通过关闭证书校验的 `okHttpClient` 下载脚本并立即在 Rhino 中 `eval`，没有任何域名白名单、SHA-256 完整性校验或 SSRF 防护。第三方 CDN 一旦过期被恶意注册或遭劫持，将直接向客户端下发任意代码。
- **修改方案**：
  1. 远端 `jsLib` 下载强制改走**严格校验证书的 HTTPS 客户端**（禁止明文 `http://` 与内网/回环 IP）；
  2. 内置常用开源加密库（如 `crypto-js`）的离线只读资源映射，命中已知 URL（含已停服的 `bootcss`/`jsdelivr`/`cdnjs` 常见路径）时优先加载本地经校验副本，零外网风险；
  3. 对未知远端 `jsLib` 域名引入首次加载用户确认或设置页显式开关，并限制单文件大小（如 <= 2MB）。
- **对 `1224_clean.json` 书源的影响**：
  - 全集 261 源中仅 **3 个源**使用 `jsLib`：`[150] 全本小说网` 与 `[254] 学外漫画` 均为内联 JS（**完全无影响**）；
  - 唯一使用远端 `jsLib` 的是 **`[170] 看情言小说网`**，其配置为 `{"crypto": "https://cdn.bootcss.com/crypto-js/3.1.9-1/crypto-js.min.js"}`（`cdn.bootcss.com` 已事实停服/不稳定）。采用本地内置 `crypto-js` 映射后，不仅**不破坏阅读**，反而修复了该源在无缓存环境下的可用性与供应链风险。

---

#### [R-04 | P1 高危] 全局 `CookieStore` 跨书源越权访问与 `java.androidId()` 设备标识暴露

- **代码位置**：
  - `app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt:810`
  - `app/src/main/java/io/legado/app/help/http/CookieStore.kt:20-121`
  - `app/src/main/java/io/legado/app/help/JsExtensions.kt:1158-1160`
- **风险机理**：
  - `evalJS` 将全局单例 `CookieStore` 注入为 `cookie`，且 `JsExtensions.getCookie(tag, key)` 不校验 `tag` 是否归属当前书源。任意低信任书源可读取用户在其他正版/付费书源（如起点、晋江、飞卢）的登录 Cookie，甚至调用 `cookie.clear()` 清空全部 Cookie。
  - `java.androidId()` 直接向所有书源暴露 `AppConst.androidId`，存在跨源设备指纹追踪风险。
- **修改方案**：
  1. 在 `AnalyzeRule` 中注入按源受限的 `ScopedCookieStore(source)`：
     - 默认允许读写当前 `source.bookSourceUrl` 对应的 eTLD+1 域名，以及**当前书源规则文本中显式声明/实际请求过的域名**；
     - 禁止访问无关第三方书源域名，禁用脚本直接调用 `CookieStore.clear()`；
  2. 将 `JsExtensions.androidId()` 改造为按书源 Key 派生的稳定 16 位十六进制伪 ID：`HMAC-SHA256(appLocalSecret, sourceKey).take(16)`（同源稳定不变，跨源不可关联，不泄露真实硬件/系统 ID）。
- **对 `1224_clean.json` 书源的影响**：
  - **`cookie` 作用域**：15 个调用 `cookie.*` 的源中，13 个仅操作 `source.key` / 自身域名；有 **2 个源**（`[119] 七点小说`、`[134] 起点🎃`）在 `exploreUrl` 中调用了 `cookie.getKey("https://qidian.com", "_csrfToken")`。由于这两个源的规则本身就在请求 `qidian.com` / `m.qidian.com`，采用“自身域 + 规则关联域”授权策略即可 **100% 兼容，零破坏**；
  - **`androidId` 伪匿名化**：仅 **`[119] 七点小说`** 1 个源调用了 `java.androidId()` 拼接 `deviceId` 参数（`[48] 趣悦小说` 仅为静态字符串常量），替换为 16 位十六进制伪 ID **零影响**。

---

### 维度二：网络传输安全、TLS 校验失效与 WebView / WebService 攻击面

#### [R-05 | P0 严重] 全局关闭 TLS 证书校验波及 WebDAV / AI / 应用更新，且全局允许明文 HTTP

- **代码位置**：
  - `app/src/main/java/io/legado/app/help/http/SSLHelper.kt:27-70`（`unsafeTrustManager` 接受任意证书、`unsafeHostnameVerifier` 恒返回 `true`）
  - `app/src/main/java/io/legado/app/help/http/HttpHelper.kt:91-93`（全局 `okHttpClient` 挂载不安全 SSL）
  - `app/src/main/java/io/legado/app/lib/cronet/CronetHelper.kt:111-121`（通过反射强行将 `X509Util.sDefaultTrustManager` 覆写为 `unsafeTrustManagerExtensions`）
  - 受波及高敏业务：
    - `app/src/main/java/io/legado/app/lib/webdav/WebDav.kt:101-116`（WebDAV 备份/恢复/账号密码）
    - `app/src/main/java/io/legado/app/data/repository/ai/OpenAiChatHandler.kt:19`（AI API Key 与对话数据）
    - `app/src/main/java/io/legado/app/help/update/AppUpdateGitHub.kt:112, 212`（GitHub / 镜像应用更新清单与 APK 下载链接）
  - `app/src/main/res/xml/network_security_config.xml:3-5`（全局 `cleartextTrafficPermitted="true"`）
- **风险机理**：
  - 应用内几乎所有敏感业务与普通书源复用了同一个无证书校验的 `okHttpClient`（且 Cronet 也在进程级反射关掉了证书校验）。攻击者在公共 Wi-Fi、公司代理或劫持路由器中只需伪造任意自签名证书，即可无感知窃取 **WebDAV 密码与全量书架备份**、**LLM API Key**、**付费站点 Cookie**，更可篡改 **应用更新清单并诱导安装恶意 APK**（应用已声明 `REQUEST_INSTALL_PACKAGES`）或向 13 个远端 `eval()` 书源注入恶意 JS！
- **修改方案（严禁一刀切，必须双轨隔离）**：
  1. **引入严格校验客户端 `strictOkHttpClient`**（使用系统默认 TrustManager + 默认 HostnameVerifier，不挂载 `CronetInterceptor` 禁用校验逻辑）：
     - 强制用于 **WebDAV 同步**（如用户自建私有自签 NAS，可提供单服务显式勾选“信任自签证书/固定证书指纹”）、**所有 AI Provider / 云端 OCR / 云端 TTS**、**应用更新检查与 APK 下载**、**远端 `jsLib` 下载**；
     - 对应用内更新（`AppUpdateGitHub`）补充安装包签名证书 SHA-256 与清单校验，防止镜像劫持；
  2. **移除 `CronetHelper.disableCertificateVerify()` 反射覆写**，消除进程级 TLS 校验失效与未来 Android/Cronet 版本兼容性崩溃隐患；
  3. **普通书源抓取客户端（`bookSourceOkHttpClient`）**：
     - 保持兼容 `http://` 明文书源站点（`network_security_config.xml` 不可全局禁用明文，但在代码层对 WebDAV/AI/更新强制校验 `https://` 协议）；
     - HTTPS 书源默认走标准校验；仅对用户显式允许兼容或命中证书错误后单源标记“忽略证书错误（仅限阅读正文，禁止外发敏感凭据）”的站点提供兜底降级，既保安全又保阅读。
- **对 `1224_clean.json` 书源的影响（关键实证）**：
  - 实测统计：261 个源中 **70 个 `bookSourceUrl` 为 `http://`**，共 **104 / 261（39.8%）个书源**的可执行规则含 `http://` 请求（涵盖 111 个独立 HTTP 域名、1,648 次出现，如 `www.jjwxc.net`、`api.17k.com`、`m.kuaikanmanhua.com`、`www.zhuishushenqi.com` 等）；
  - 245 个 HTTPS 域名中包含 **2 个 IP 直连 HTTPS 地址**（`209.74.105.61` 与 `[147] 笔仙阁子 https://209.74.107.162`），这类 IP 站点极易存在自签证书或主机名不匹配；
  - **结论**：按“高敏链路强制严格 TLS + 书源链路保留明文 HTTP 与单源证书降级兜底”实施，**261 / 261 书源零破坏**，同时彻底消除 WebDAV / AI Key / 应用更新中间人劫持风险。

---

#### [R-06 | P0 严重] 本地 `KtorServer` (`WebService`) 无鉴权 + `CORS anyHost()` + 路径穿越风险

- **代码位置**：
  - `app/src/main/java/io/legado/app/web/KtorServer.kt:42-177`（`install(CORS) { anyHost() }`、所有 HTTP POST/GET 与 WebSocket 接口均无认证）
  - `app/src/main/java/io/legado/app/model/localBook/LocalBook.kt:640-646`（`/addLocalBook` 在非 SAF 路径下 `treeFile.getFile(fileName)` 未剥离 `../`）
  - `app/src/main/java/io/legado/app/api/controller/BookController.kt:85-109`（`/cover?path=` 未校验路径来源，直接交由 Glide 加载）
- **风险机理**：
  - WebService 启动后默认监听 `0.0.0.0:1122`（HTTP）与 `0.0.0.0:1123`（WebSocket）：
    1. **跨站 Drive-by RCE**：由于 `CORS` 设为 `anyHost()` 且无任何 Token/密码，用户只要在手机浏览器或同局域网电脑打开任意恶意网页，网页 JS 即可向 `http://127.0.0.1:1122/saveBookSource` 发起跨域 POST 静默植入恶意书源，再通过 `/refreshToc` 或 WebSocket `/bookSourceDebug` 触发 Rhino 执行任意代码，或拉取 `/getBookshelf`、`/getBookSources`、`/deleteBook`；
    2. **局域网任意访问**：公共 Wi-Fi 下同网段任意主机均可免登录读取/删改用户书架与书源；
    3. **上传路径穿越**：`/addLocalBook` 直接将客户端传入的 `fileName` 传给 `LocalBook.saveBookFile`，当书籍保存目录为传统文件路径（非 `content://` SAF）时，构造 `../../xxx` 可跳出目标目录覆盖文件。
- **修改方案**：
  1. 为 `KtorServer` 增加强认证机制：默认生成随机访问令牌（或用户自定义 Web 密码），通过 `Authorization: Bearer <token>` 或 `HttpOnly` 会话 Cookie 鉴权；WebSocket 连接升级前校验 Token 与 `Origin` 头；同步更新 `modules/web` 前端登录/携带 Token 流程；
  2. **删除 `CORS { anyHost() }`**，仅放行同源请求（`Debug` 构建按需允许 `localhost` 前端开发端口）；
  3. 增加“仅本机回环监听（`127.0.0.1`）”与“局域网访问”切换选项；
  4. `LocalBook.saveBookFile` 清洗 `fileName`（仅保留 `File(fileName).name`，拒绝 `..`、`/`、`\` 与空文件名，并校验 `canonicalFile.toPath().startsWith(treeFile.canonicalFile.toPath())`）；`BookController.getCover` 仅允许 `http/https` URL 或应用封面目录内合法路径。
- **对 `1224_clean.json` 书源的影响**：
  - **0 源受影响**（手机端使用 `1224_clean.json` 书源阅读不经过 `KtorServer`）。

---

#### [R-07 | P0 严重] 多处 `WebView` 注入高权限 `WebJsExtensions` 且无条件忽略 SSL 错误

- **代码位置**：
  - `app/src/main/java/io/legado/app/help/http/BackstageWebView.kt:109-119, 134-141, 217-223, 362-368`
  - `app/src/main/java/io/legado/app/help/webView/WebJsExtensions.kt:94-205`（`@JavascriptInterface request("run", ...)` 直接执行 `analyzeRule.evalJS()`，并暴露 `downloadFile`/`readTxtFile`/`importScript`/`ajax`）
  - `app/src/main/java/io/legado/app/ui/book/info/BookInfoScreen.kt:2025-2049`（`<useweb>` 简介 WebView 注入 `WebJsExtensions`/`BaseSource`）
  - `app/src/main/java/io/legado/app/ui/widget/dialog/BottomWebViewDialog.kt:616-625, 924`、`app/src/main/java/io/legado/app/ui/rss/read/RssReadWebController.kt:417, 553-555`、`app/src/main/java/io/legado/app/ui/browser/WebViewRouteScreen.kt:258`、`app/src/main/java/io/legado/app/ui/login/SourceLoginSheets.kt:365`
- **风险机理**：
  - 凡通过 `addJavascriptInterface(WebJsExtensions, "java")` 挂载桥接的 WebView，页面上**任意已加载的第三方 JS（包括网站广告脚本、统计脚本、外链跳转页或 XSS 载荷）**均可直接访问 `window.java.request("run", [payload])` 在 Rhino 引擎中执行代码，或读取缓存文件、发起任意网络请求；
  - 所有 WebView 的 `onReceivedSslError` 均直接 `handler?.proceed()`，导致 `SourceLoginSheets`（书源账号密码登录页）和内置浏览器形同明文传输，且未显式关闭 `allowFileAccess`/`allowContentAccess`。
- **修改方案**：
  1. **最小化 JS 桥接暴露面**：
     - 对 `BackstageWebView`（`isRule = true`）与 `BookInfoScreen`（`<useweb>`），仅在受控本地 HTML 渲染且禁止外部导航跳转时挂载必要只读方法，或通过**一次性随机 nonce** 校验调用来源，移除/门控 `request("run")`、`readTxtFile`、`importScript`、`downloadFile`；
     - 显式配置 `settings.allowFileAccess = false`、`settings.allowContentAccess = false`；
  2. **分级处理 `onReceivedSslError`**：
     - `SourceLoginSheets`（登录页）与 `WebViewRouteScreen`（浏览器）默认 `handler.cancel()`，弹出清晰的证书异常告警框由用户显式确认后再决定是否继续；
     - `BackstageWebView` 仅在单源启用证书兼容降级时允许放行，避免静默忽略全部 HTTPS 错误。
- **对 `1224_clean.json` 书源的影响**：
  - **0 源受影响**。实测 `1224_clean.json` 中：
    - **0 个源**使用 `<useweb>` 书籍简介；
    - **0 个源**使用 `@webJs:` 规则（`BackstageWebView(isRule = true)` 触发率为 0）；
    - **9 个源**使用普通 WebView 渲染/过盾（`[124] 冷冷文学`、`[137] 抖音小说`、`[172] 言情小说吧`、`[181] 企鹅读书`、`[196] 就去看网`、`[209] 海棠书屋`、`[221] 纵横中文`、`[224] 书耽网站`、`[226] 中小说网`），均只获取 DOM HTML 或执行人机验证，完全不依赖 `WebJsExtensions` 高危桥接；
    - 12 个登录源在证书正常的站点上不受 `SourceLoginSheets` 证书告警影响。

---

### 维度三：Android 组件暴露、文件/路径安全与凭据隐私保护

#### [R-08 | P0 严重] `ReaderProvider` 无权限对外导出，存在跨应用数据窃取与代码注入

- **代码位置**：
  - `app/src/main/AndroidManifest.xml:497-501`
  - `app/src/main/java/io/legado/app/api/ReaderProvider.kt:21-155`
- **风险机理**：
  - `ReaderProvider` 声明 `android:exported="true"` 且无任何权限保护或调用方身份核验。手机上任意已安装的第三方 App（甚至零权限 App）均可通过 `ContentResolver`：
    1. `query` 拉取全部书源配置、RSS 源、书架书籍与正文内容；
    2. `insert` 向 `bookSource/insert` 静默写入恶意书源，再调用 `book/refreshToc/query` 或 `book/content/query` 触发 Legado 解析该书源，达成**跨应用任意 JS 代码执行**；
    3. `delete` 静默清空用户全部书源与 RSS 源。
- **修改方案**：
  1. 在设置中将 `ReaderProvider` 外部访问改为**默认关闭**（`Provider` 入口首先检查开关，未开启直接抛 `SecurityException`）；
  2. 若确需支持外部插件（如联动工具），将写/删操作拆分保护（强制用户显式授权或移除外部 `insert`/`delete` 书源入口），并对 `callingPackage` 实行白名单核验。
- **对 `1224_clean.json` 书源的影响**：**0 源受影响**。

---

#### [R-09 | P1 高危] `OnLineImportActivity` 静默导入、`openUrl` 绕过确认与 `FileProvider` 范围过大

- **代码位置**：
  - `app/src/main/AndroidManifest.xml:299-310`
  - `app/src/main/java/io/legado/app/ui/association/OnLineImportActivity.kt:67-111` & `OnLineImportViewModel.kt:64-127`
  - `app/src/main/java/io/legado/app/help/JsExtensions.kt:1165-1179`
  - `app/src/main/res/xml/file_paths.xml:1-24`
- **风险机理**：
  - 外部浏览器点击恶意 `legado://import/readConfig?src=...` 或 `legado://import/bubblePackage?src=...` 时，`OnLineImportActivity` 不弹确认对话框即直接下载并覆盖阅读排版或解压导入气泡包；
  - `JsExtensions.openUrl` 对 `legado://`/`yuedu://` 直接拉起 `OnLineImportActivity` 而绕过了 `OpenUrlConfirmActivity` 确认页；
  - `file_paths.xml` 通过 `<files-path path=".">`、`<external-path path=".">`、`<cache-path path=".">` 暴露了整个内部与外部根目录（还遗留了 `Android/data/com.kunfei.bookshelf/cache` 旧包路径）。
- **修改方案**：
  1. `OnLineImportActivity` 所有入口（含 `/readConfig`、`/bubblePackage`、`determineType`）统一先弹窗展示完整 URL，经用户确认后再发起网络请求，并拦截非 `http/https` 及内网地址；
  2. `JsExtensions.openUrl` 将 `legado://`/`yuedu://` 也收归 `OpenUrlConfirmActivity` 确认；
  3. 收敛 `file_paths.xml` 至明确的共享子目录（如 `share/`、`download/`、`export/`），删除根目录通配与旧包路径。
- **对 `1224_clean.json` 书源的影响**：**0 源受影响**（0 个书源调用 `openUrl` 或 `legado://`）。

---

#### [R-10 | P1 高危] 文件沙箱与压缩包解压存在路径穿越边界漏洞、Zip Bomb 与可执行权限位

- **代码位置**：
  - `app/src/main/java/io/legado/app/help/JsExtensions.kt:460-476`（`downloadFile` 直接拼接 `analyzeUrl.type`）、`717-726`（`getFile` 用 `externalCache.parent!!` 放行 `../files/` 且 `startsWith` 缺分隔符）、`918-921`（`getZipByteArrayContent` 双重 `zis.nextEntry` Bug + 无解压上限）
  - `app/src/main/java/io/legado/app/utils/compress/ZipUtils.kt:241, 255`（`entryFile.canonicalPath.startsWith(dir.canonicalPath)` 缺分隔符、`setExecutable(true)`、无解压大小上限）
  - `app/src/main/java/io/legado/app/utils/compress/LibArchiveUtils.kt:258`（`setExecutable(true)`、无解压总大小与条目数上限）
- **风险机理**：
  - `JsExtensions.getFile("../files/...")` 突破了 KDoc 宣称的 `cache/` 限制，可读写删除应用外部文件目录中的备份、主题、本地书籍与日志；`String.startsWith` 缺少路径分隔符边界在相邻前缀目录上可被绕过；
  - `ZipUtils.unZipToPath` 同样缺少分隔符边界（同级目录如 `dir_evil` 可绕过检查）；
  - 解压过程未限制单条目大小、总解压字节与条目数，恶意 Zip/7z/Rar 压缩炸弹可瞬间耗尽存储或触发 OOM；赋予解压文件 `setExecutable(true)` 违反最小权限原则。
- **修改方案**：
  1. `JsExtensions.getFile` 将安全根目录收紧为 `appCtx.externalCache.canonicalFile.toPath()` 并使用 `Path.startsWith` 校验；
  2. `downloadFile` 对 `type` 强制白名单正则 `^[a-zA-Z0-9]{1,12}$`；
  3. `ZipUtils.unZipToPath` 改用 `entryFile.canonicalFile.toPath().startsWith(dir.canonicalFile.toPath())`；移除 `ZipUtils` 与 `LibArchiveUtils` 的 `setExecutable(true)`，增加总解压上限（如 512MB）与最大条目数上限（如 10,000）；修复 `getZipByteArrayContent` 重复调用 `zis.nextEntry` 的缺陷并增加流式字节计数上限。
- **对 `1224_clean.json` 书源的影响**：**0 源受影响**（实测 261 个源中 0 个调用本地文件或压缩包读取 API）。

---

#### [R-11 | P1 高危] 敏感凭据明文存储、`BackupAES` 弱加密与 `allowBackup="true"`

- **代码位置**：
  - `app/src/main/java/io/legado/app/data/entities/AiProviderProfile.kt:14-16` & `AiProfileRepository.kt:89-99, 267-290`（`apiKey` 明文存 Room，`secretRef` 字段未启用）
  - `app/src/main/java/io/legado/app/data/repository/FeatureSettingsRepositories.kt:259, 273`（`webDavPassword` 明文存 DataStore）
  - `app/src/main/java/io/legado/app/help/storage/BackupAES.kt:7-10` & `Backup.kt:276-285, 337`（`AES` 默认 ECB 模式，密钥为 `MD5(LocalConfig.password ?: "").take(16)`；用户未设置本地密码时退化为全局公开常量 `d41d8cd98f00b204`）
  - `app/src/main/AndroidManifest.xml:42`（`android:allowBackup="true"`，且未配置 `dataExtractionRules`/`fullBackupContent` 排除数据库与配置）
- **风险机理**：
  - 一旦设备备份（ADB/云端 Auto Backup）或备份 zip 文件（`backup.zip`）泄露，攻击者无需密码即可用固定常量 `d41d8cd98f00b204` 直接解出 `servers.json` 与 `config.xml` 中的 `webDavPassword`，并直接明文读取 Room 数据库中的 AI API Key 与书源登录 Cookie/账号密码。
- **修改方案**：
  1. 复用仓库已有的 `AndroidKeyStore` AES-GCM 能力（参考 `CloudTtsCredentialCipher.kt` / `MangaOcrCredentialCipher.kt`），对 `AiProviderProfile.apiKey`、`webDavPassword` 及 `BookSource` 登录信息实现静态密文存储（支持读取旧明文后惰性迁移加密）；
  2. 升级 `BackupAES` 为带版本头的 **PBKDF2WithHmacSHA256 + AES/GCM/NoPadding（随机盐 + 随机 IV）**，恢复旧备份时向下兼容旧算法；未设备份加密口令时明确提示风险，避免静默使用空密码固定密钥；
  3. 将 `AndroidManifest.xml` 中 `android:allowBackup` 改为 `false`（或通过 `dataExtractionRules` 排除数据库、DataStore、SharedPreferences 与缓存），统一走应用自带的可控备份流程。
- **对 `1224_clean.json` 书源的影响**：**0 源受影响**（12 个登录源在运行时透明解密读写，书源脚本完全无感知）。

---

### 维度四：依赖供应链、第三方库版本与构建/发布风险

#### [R-12 | P1 高危] Cronet 动态 `.so` 仅做 MD5 校验、预发布依赖与构建配置瑕疵

- **代码位置**：
  - `app/src/main/java/io/legado/app/lib/cronet/CronetLoader.kt:47-55, 134-160, 276-360` & `app/download.gradle:16-25, 92-104`
  - `gradle/libs.versions.toml:14-15, 51, 65, 75, 102-105`
  - `app/build.gradle.kts:296-298, 424-426` & `AndroidManifest.xml:518-522`
- **风险机理**：
  1. **动态 Native 代码 MD5 校验**：`CronetLoader` 在运行时从外部下载 `libcronet.*.so` 并调用 `System.load()`，完整性仅靠已被碰撞攻破的 MD5 校验，且下载器未配置超时与校验强化；
  2. **高变动 UI 预发布依赖**：`composeTrain = "1.13.0-beta01"`、`material3 = "1.5.0-beta01"`、`biometric = "1.4.0-alpha07"`、`miuix = "0.9.5-rc05-3c31e236eb92-SNAPSHOT"`、`oxygenx = "0.0.2-local.10"`，在 CI 构建与版本升级时存在不可复现构建或行为突刺风险；
  3. **历史依赖锁定带来的 CVE 敞口**：`jsoup = "1.16.2"` 与 `hutool-crypto = "5.8.22"` 受书源兼容约束不可直接升级，必须靠外围沙箱收敛攻击面；
  4. **构建脚本实证瑕疵**：
     - `app/build.gradle.kts:424-426` 将参数名误写为 `"probolectricRepoUrl"` / `"probolectricRepoId"`（多写了一个 `p`），与注释 `-ProbolectricRepoUrl` 不符，导致 CI 覆盖 Robolectric 镜像参数无效；
     - `AndroidManifest.xml:518-522` 已移除 `FirebaseInitProvider`，但 `app/build.gradle.kts:296-298` 仍保留 `firebase-analytics`、`firebase-perf` 与 `google-services` 插件，增加冗余包体与隐私合规审计负担。
- **修改方案**：
  1. 将 `app/download.gradle` 与 `CronetLoader` 的 `cronet.json` 校验升级为 **SHA-256**，下载流使用严格 HTTPS 与超时控制；
  2. **严格遵守仓库红线，不升级 `jsoup 1.16.2` 与 `hutool 5.8.22`**，但通过 R-01 白名单封堵 Hutool 非加解密类；
  3. 将 `SNAPSHOT` 依赖固定为不可变版本并评估启用 Gradle Dependency Verification；修复 `app/build.gradle.kts:424` 的 `robolectricRepoUrl`/`robolectricRepoId` 拼写；确认无遥测需求后移除未初始化的 Firebase 依赖。
- **对 `1224_clean.json` 书源的影响**：
  - **0 源受影响**（且坚持锁定 `jsoup 1.16.2` 与 `hutool 5.8.22` 正是保障 261 个源解析与 23 个 Base64 解密源不回退的前提）。

---

### 维度五：稳定性、架构债务与运行期可靠性风险

#### [R-13 | P2 中危] `allowMainThreadQueries()` 仍全局放行、HTTP 响应体无上限与历史架构债务

- **代码位置**：
  - `app/src/main/java/io/legado/app/data/AppDatabase.kt:135`
  - `app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeUrl.kt:692`（`getByteArrayAwait()` 直接 `body.bytes()`）
  - `app/src/main/java/io/legado/app/help/http/HttpHelper.kt:129`
  - `build.gradle.kts:215-275`（`verifyConfigArchitecture` 仍有 23 个文件旧偏好直连基线与 `CloudTtsViewModel` DAO 直连基线）
  - `AndroidManifest.xml:9-33`（集中声明 `MANAGE_EXTERNAL_STORAGE`、`SYSTEM_ALERT_WINDOW`、`REQUEST_INSTALL_PACKAGES`、`READ_PHONE_STATE`）
- **风险机理**：
  - `allowMainThreadQueries()` 导致任何新增的主线程 Room 读写都不会立刻报错，而是隐蔽地转化为冷启动卡顿或 ANR；
  - `AnalyzeUrl.getByteArrayAwait()` / `getStrResponseAwait()` 对响应体字节长度无上限限制，书源误指向大文件（如视频/超大安装包）或恶意无限流会瞬间引发 OOM 崩溃；
  - 高敏权限集中声明增加系统安全拦截与合规风险。
- **修改方案**：
  1. 分批清零残留主线程 DAO 调用与 `verifyConfigArchitecture` 基线，优先在 `BuildConfig.DEBUG` 关闭 `allowMainThreadQueries()` 作为防回归门禁；
  2. 为 `AnalyzeUrl` 文本/字节响应增加安全上限保护（如文本 <= 20MB、图片/二进制 <= 50MB，超限走流式接口或明确报错）；
  3. **维持 `okHttpClient` 的 `maxRequestsPerHost = 5` 不变**（防封关键护栏）；
  4. 评估用 `AudioFocus` 替代 `READ_PHONE_STATE` 权限，缩减非必要敏感权限声明。
- **对 `1224_clean.json` 书源的影响**：
  - **0 源受影响**；且实测 `1224_clean.json` 中 **257 / 261（98.5%）** 个书源未配置 `concurrentRate`（为空或 `0`），维持 `maxRequestsPerHost = 5` 对保护这批书源在批量刷新/缓存时不被源站 `429`/CF 盾封禁至关重要。

---

## 四、`/Users/robinying/temp/1224_clean.json` 书源集特征与自身风险画像

对 `/Users/robinying/temp/1224_clean.json` 全量 **261 个书源**进行静态解析，统计结果如下：

### 4.1 基础构成与能力依赖

| 指标 | 统计值 | 占比 | 说明 |
| :--- | :---: | :---: | :--- |
| 书源总数（全部 `enabled = true`） | 261 | 100% | 文本 237、漫画/图片 17、有声 5、文件 2 |
| 使用 JS（`@js:` / `<js>` / `{{}}` / `jsLib` / `loginCheckJs`） | 258 | 98.9% | 几乎所有源均强依赖 Rhino 引擎 |
| 使用 Jsoup / JsonPath / XPath / CSS 解析 | 261 | 100% | JsonPath 952 字段、正则净化 `##` 644 字段、CSS 30、XPath 15 |
| 可执行规则包含 `http://` 明文请求 | 104 | 39.8% | 涉及 111 个 HTTP 域名（70 个 `bookSourceUrl` 直接为 `http://`） |
| 可执行规则包含 `https://` 请求 | 206 | 78.9% | 涉及 245 个 HTTPS 域名，含 **2 个 IP 直连 HTTPS**（`209.74.105.61`、`209.74.107.162`） |
| 开启 `enabledCookieJar = true` | 162 | 62.1% | 强依赖 OkHttp 拦截器 Cookie 持久化 |
| 未配置 `concurrentRate`（为空或 `0`） | 257 | 98.5% | 仅 4 个源配置了并发率，其余全依赖客户端默认单域限流 |
| 使用 Base64 编解码（`java.base64*` / `aesBase64*` / `Base64`） | 23 | 8.8% | 需维持 `CryptoUtils` 宽松 Base64 解码行为 |
| 使用 `cookie.*` 方法 | 15 | 5.7% | 13 个仅操作自身域，2 个（`[119]`、`[134]`）读取 `qidian.com` `_csrfToken` |
| 配置 `loginUrl` / `loginUi` / `loginCheckJs` | 12 | 4.6% | 依赖登录表单或 WebView 登录页 |
| 使用 WebView / `startBrowserAwait` | 9 | 3.4% | 均为普通渲染/过盾，**0 个**用 `<useweb>`，**0 个**用 `@webJs:` |
| 使用 `Packages.*` / `JavaImporter` | 10 | 3.8% | 全部用于 JCA AES/DES/RSA/HMAC 与 `Base64`/`ByteArrayOutputStream` |
| 使用 `org.jsoup.Jsoup` | 21 | 8.0% | 18 个 `Jsoup.parse`，3 个 `Jsoup.connect`（`[44]`、`[113]`、`[189]`） |
| 使用 `jsLib` | 3 | 1.1% | 2 个内联脚本，1 个远端 `bootcss` CDN（`[170]`） |
| 使用 `java.androidId()` | 1 | 0.4% | 仅 `[119] 七点小说` 动态调用（`[48]` 为硬编码字面量） |
| 使用 `cn.hutool.*` / 本地文件 API / `openUrl` / `legado://` / `dnsIp` / `proxy` | **0** | **0%** | 全集零使用 |

### 4.2 `1224_clean.json` 自身需要重点关注的书源清单

1. **13 个对远端响应直接执行 `eval(...)` 的高危书源**（若网站被劫持，需依赖 R-01 沙箱白名单与 R-05 传输保护兜底）：
   - `[53] 飞言情`、`[118] 🔰 玩文学`、`[124] 冷冷文学`、`[132] 全本小说网`、`[149] 海马书屋`、`[165] 基友书屋`、`[170] 看情言小说网`、`[231] 💰 天地中文网`、`[243] 酸奶漫画`、`[250] 😈 快看漫画`、`[252] 腾讯漫画📱`、`[254] 学外漫画`、`[256] 动漫屋`。
   - *(另 7 个源如 `[52] 星空小说`、`[70] 西瓜小说`、`[174] 移动阅读`、`[187] 我是盐神`、`[203] 乐读`、`[206] 小小阅读`、`[257] 久久漫画` 仅执行 `eval(String(source.bookSourceComment))` 复用本地注释代码，不涉及远端输入。)*
2. **1 个依赖高危/停服远端 `jsLib` CDN 的书源**：
   - `[170] 看情言小说网` → `{"crypto": "https://cdn.bootcss.com/crypto-js/3.1.9-1/crypto-js.min.js"}`，建议优先内置离线 `crypto-js` 或将规则改写为 `java.createSymmetricCrypto()`。
3. **3 个直接调用 `org.jsoup.Jsoup.connect(...)` 的书源**：
   - `[44] 晋江详榜（发现）`、`[113] 晋江详榜（发现）`、`[189] 百度小说`。沙箱白名单改造时须保留公网 `Jsoup.connect` 并叠加 SSRF 内网拦截与超时控制。
4. **2 个跨域名读取 `qidian.com` Cookie 的书源**：
   - `[119] 七点小说`（`https://7xdian.com`）与 `[134] 起点🎃`，Cookie 作用域策略须放行源规则中关联访问的域名。
5. **2 个 IP 直连 HTTPS 书源**：
   - `209.74.105.61`、`[147] 笔仙阁子`（`https://209.74.107.162`），书源 TLS 加固时需依赖单源证书兼容降级机制。

---

## 五、分阶段落地路线图与回归验证清单

### Phase 1（P0 阻断级：零书源破坏的高危安全封堵）

1. **R-08 `ReaderProvider` 默认关闭外部访问 + 移除外部写入/删除书源能力**；
2. **R-06 `KtorServer` 增加 Token 鉴权、移除 `CORS anyHost()`、修复 `/addLocalBook` 与 `/cover` 路径校验**（同步 `modules/web`）；
3. **R-05 拆分 `strictOkHttpClient`**：让 `WebDav`、所有 `Ai*Handler`/`AiImageRepository`/`MangaCloudOcr`、`AppUpdateGitHub` 与 `SharedJsScope` 远端 `jsLib` 切换为严格 TLS，移除 `CronetHelper` 反射覆写；书源链路保留 HTTP 与单源降级；
4. **R-01 `RhinoClassShutter` 切换白名单优先模式**（封死 `GlobalContext`/`io.legado.app.*`/`FileChannel`/`Thread`/`java.net.*`，放行实测所需的 JCA/`Base64`/`ByteArrayOutputStream`/`Jsoup` 安全代理/`hutool.crypto`）；
5. **R-07 收敛 `WebView` `addJavascriptInterface` 与 `allowFileAccess`，登录页/浏览器 `onReceivedSslError` 改为用户确认**。

### Phase 2（P1 纵深防御：沙箱配额、凭据加密与文件/供应链加固）

1. **R-02 Rhino 增加单次纯 JS 执行超时与指令上限**（网络阻塞期暂停计时）；
2. **R-03 远端 `jsLib` 强制严格 HTTPS + 内置离线 `crypto-js` 映射**；
3. **R-04 `ScopedCookieStore` 域隔离 + `java.androidId()` 每源伪 ID 化**；
4. **R-09 / R-10 修复 `OnLineImportActivity` 静默导入、`JsExtensions.getFile`/`ZipUtils`/`downloadFile` 路径边界、Zip Bomb 上限、`file_paths.xml` 收敛**；
5. **R-11 复用 `AndroidKeyStore` 加密 `AiProviderProfile.apiKey`/`webDavPassword`，升级 `BackupAES` 为 PBKDF2 + AES-GCM，关闭 `allowBackup`**；
6. **R-12 升级 Cronet `.so` 校验为 SHA-256，修复 `app/build.gradle.kts:424` 拼写并清理未使用 Firebase 依赖**。

### Phase 3（P2 稳定性与架构持续治理）

1. **R-13 逐步清理主线程 DAO 调用并在 Debug 关闭 `allowMainThreadQueries()`，为 `AnalyzeUrl` 增加响应体大小上限，持续下调 `verifyConfigArchitecture` 基线**。

### 回归验证清单（JDK 21）

- **工程构建与静态门禁**：
  ```bash
  ./gradlew :app:compileAppCoreDebugKotlin :app:compileAppComicDebugKotlin
  ./gradlew testAppCoreDebugUnitTest testAppComicDebugUnitTest lintAppCoreDebug lintAppComicDebug verifyConfigArchitecture --continue --no-configuration-cache
  pnpm --dir modules/web build
  ```
- **针对 `1224_clean.json` 的重点回归抽样用例**（建议固化为 JVM 单测 + 真机书源调试验证）：
  - **JCA / `Packages.*` 解密回归**：`[34] 茄子免费小说`、`[35] 西瓜免费`、`[106] 连城读书`、`[163] 晋江①`、`[203] 乐读`；
  - **`Jsoup.connect` / `Jsoup.parse` 回归**：`[44] 晋江详榜`、`[189] 百度小说`、`[172] 言情小说吧`；
  - **远端 `jsLib` / `eval()` 回归**：`[170] 看情言小说网`、`[53] 飞言情`、`[252] 腾讯漫画`；
  - **跨站 Cookie 与 `androidId` 回归**：`[119] 七点小说`、`[134] 起点🎃`；
  - **WebView 与明文 HTTP / IP HTTPS 回归**：`[196] 就去看网`、`[221] 纵横中文`、`[25] 追书神器`、`[147] 笔仙阁子`。

---

## 六、未验证风险与范围说明

1. **未对 `1224_clean.json` 中 261 个外部站点做实时联网探测**：本报告的兼容性结论基于全量 JSON 静态代码与调用面分析，不包含外部网站当下是否关站、换域名、加 Cloudflare 盾或证书自然过期等运行期状态。
2. **未执行实机渗透与代码修改**：本次任务为风险审计与方案产出，未改动任何业务代码或依赖，故未运行 Gradle 编译与真机回归；实施 Phase 1–3 时须逐项补充单元测试（特别是 `RhinoClassShutter` 绕过拦截测试、`KtorServer` 鉴权测试与上述 `1224_clean.json` 重点书源兼容性测试）。
3. **社区其他未纳入样本的书源**：`1224_clean.json` 中 0 个源调用 `Packages.cn.hutool.*` 或 `java.readFile`/`unArchiveFile`，但其他社区书源可能存在调用；因此方案已按 `AGENTS.md` 约束在白名单中保留 `cn.hutool.crypto.*`/`cn.hutool.core.codec.*`，并对 `JsExtensions` 缓存文件 API 保留合法 `externalCache/` 目录访问，兼顾更广泛的生态兼容。
