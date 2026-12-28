package io.legado.app.web

import android.graphics.Bitmap
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.serialization.gson.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.utils.io.readAvailable
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import io.legado.app.BuildConfig
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.BookController
import io.legado.app.api.controller.BookSourceController
import io.legado.app.api.controller.ReplaceRuleController
import io.legado.app.api.controller.RssSourceController
import io.legado.app.model.localBook.LocalBook
import io.legado.app.service.WebService
import io.legado.app.utils.LogUtils
import io.legado.app.utils.stackTraceStr
import io.legado.app.web.socket.BookSearchWebSocket
import io.legado.app.web.socket.BookSourceDebugWebSocket
import io.legado.app.web.socket.RssSourceDebugWebSocket
import io.legado.app.web.utils.AssetsWeb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom

class KtorServer(
    private val port: Int,
    val sessionToken: String = generateSessionToken()
) {
    private var server: EmbeddedServer<*, *>? = null
    private var wsServer: EmbeddedServer<*, *>? = null
    private val assetsWeb = AssetsWeb("web")

    fun start() {
        server = embeddedServer(CIO, port = port) {
            install(IgnoreTrailingSlash)
            install(ContentNegotiation) {
                gson {
                    setLenient()
                }
            }
            // 移除 CORS anyHost()，阻断任意恶意网页对本机 127.0.0.1:1122 的跨站攻击；
            // 仅在 Debug 构建下放行本机前端开发服务器地址。
            if (BuildConfig.DEBUG) {
                install(CORS) {
                    allowHost("localhost:5173")
                    allowHost("127.0.0.1:5173")
                    allowHost("localhost:4173")
                    allowHost("127.0.0.1:4173")
                    allowHeader(HttpHeaders.ContentType)
                    allowHeader(HttpHeaders.Authorization)
                    allowHeader(TOKEN_HEADER)
                    allowCredentials = true
                    allowMethod(HttpMethod.Options)
                    allowMethod(HttpMethod.Post)
                    allowMethod(HttpMethod.Get)
                }
            }

            routing {
                post("/saveBookSource") { handlePost { BookSourceController.saveSource(it) } }
                post("/saveBookSources") { handlePost { BookSourceController.saveSources(it) } }
                post("/deleteBookSources") { handlePost { BookSourceController.deleteSources(it) } }
                post("/saveBook") { handlePost { BookController.saveBook(it) } }
                post("/deleteBook") { handlePost { BookController.deleteBook(it) } }
                post("/saveBookProgress") { handlePost { BookController.saveBookProgress(it) } }
                post("/addLocalBook") {
                    if (!ensureAuthorized()) return@post
                    WebService.serve()
                    val multipart = call.receiveMultipart()
                    var fileName: String? = null
                    val tempFile = File(appCtx.cacheDir, "upload_${System.currentTimeMillis()}")
                    try {
                        multipart.forEachPart { part ->
                            when (part) {
                                is PartData.FormItem -> {
                                    if (part.name == "fileName") fileName = part.value
                                }
                                is PartData.FileItem -> {
                                    val channel = part.provider()
                                    tempFile.outputStream().use { output ->
                                        val buffer = ByteArray(8192)
                                        while (true) {
                                            val bytesRead = channel.readAvailable(buffer)
                                            if (bytesRead == -1) break
                                            output.write(buffer, 0, bytesRead)
                                        }
                                    }
                                    if (fileName == null) {
                                        fileName = part.originalFileName
                                    }
                                }
                                else -> {}
                            }
                            part.dispose()
                        }
                        if (fileName != null && tempFile.exists()) {
                            val returnData = withContext(Dispatchers.IO) {
                                kotlin.runCatching {
                                    tempFile.inputStream().use {
                                        val uri = LocalBook.saveBookFile(it, fileName!!)
                                        LocalBook.importFile(uri)
                                        ReturnData().setData(true)
                                    }
                                }.getOrElse {
                                    LogUtils.e(TAG, it.stackTraceStr)
                                    ReturnData().setErrorMsg(it.localizedMessage ?: "Save book error")
                                }
                            }
                            respondReturnData(returnData)
                        } else {
                            call.respond(HttpStatusCode.BadRequest, "Missing fileName or fileData")
                        }
                    } finally {
                        if (tempFile.exists()) tempFile.delete()
                    }
                }
                post("/saveReadConfig") { handlePost { BookController.saveWebReadConfig(it) } }
                post("/saveRssSource") { handlePost { RssSourceController.saveSource(it) } }
                post("/saveRssSources") { handlePost { RssSourceController.saveSources(it) } }
                post("/deleteRssSources") { handlePost { RssSourceController.deleteSources(it) } }
                post("/saveReplaceRule") { handlePost { ReplaceRuleController.saveRule(it) } }
                post("/deleteReplaceRule") { handlePost { ReplaceRuleController.delete(it) } }
                post("/testReplaceRule") { handlePost { ReplaceRuleController.testRule(it) } }

                get("/getBookSource") { handleGet { BookSourceController.getSource(it) } }
                get("/getBookSources") { handleGet { BookSourceController.sources } }
                get("/getBookshelf") { handleGet { BookController.getBookshelf(it) } }
                get("/getChapterList") { handleGet { BookController.getChapterList(it) } }
                get("/refreshToc") { handleGet { BookController.refreshToc(it) } }
                get("/getBookContent") { handleGet { BookController.getBookContent(it) } }
                get("/cover") { handleGet { BookController.getCover(it) } }
                get("/image") { handleGet { BookController.getImg(it) } }
                get("/getReadConfig") { handleGet { BookController.getWebReadConfig() } }
                get("/getRssSource") { handleGet { RssSourceController.getSource(it) } }
                get("/getRssSources") { handleGet { RssSourceController.sources } }
                get("/getReplaceRules") { handleGet { ReplaceRuleController.allRules } }

                get("{...}") {
                    WebService.serve()
                    // 当用户通过带 ?token=<sessionToken> 的地址访问 Web 控制台时，写入 HttpOnly SameSite=Strict Cookie
                    val queryToken = call.request.queryParameters[TOKEN_PARAM]
                    if (queryToken != null && isValidToken(queryToken, sessionToken)) {
                        call.response.cookies.append(
                            Cookie(
                                name = TOKEN_COOKIE,
                                value = sessionToken,
                                path = "/",
                                httpOnly = true,
                                extensions = mapOf("SameSite" to "Strict")
                            )
                        )
                    }
                    var uri = call.request.path()
                    if (uri.endsWith("/")) uri += "index.html"
                    val inputStream = assetsWeb.getInputStream(uri)
                    if (inputStream != null) {
                        inputStream.use { stream ->
                            call.respondOutputStream(ContentType.parse(assetsWeb.getMimeType(uri))) {
                                stream.copyTo(this)
                            }
                        }
                    } else {
                        call.respond(HttpStatusCode.NotFound)
                    }
                }
            }
        }.start(wait = false)
    }

    fun startWebSocket(wsPort: Int) {
        wsServer = embeddedServer(CIO, port = wsPort) {
            install(WebSockets)
            routing {
                webSocket("/bookSourceDebug") {
                    if (!ensureWebSocketAuthorized()) return@webSocket
                    BookSourceDebugWebSocket(this).handle()
                }
                webSocket("/rssSourceDebug") {
                    if (!ensureWebSocketAuthorized()) return@webSocket
                    RssSourceDebugWebSocket(this).handle()
                }
                webSocket("/searchBook") {
                    if (!ensureWebSocketAuthorized()) return@webSocket
                    BookSearchWebSocket(this).handle()
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        server?.stop(0, 0)
        wsServer?.stop(0, 0)
    }

    private suspend fun RoutingContext.ensureAuthorized(): Boolean {
        val provided = extractToken(call.request)
        if (!isValidToken(provided, sessionToken)) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ReturnData().setErrorMsg("未授权：请使用应用通知栏中的带令牌链接或携带认证令牌访问")
            )
            return false
        }
        return true
    }

    private suspend fun DefaultWebSocketServerSession.ensureWebSocketAuthorized(): Boolean {
        val origin = call.request.headers[HttpHeaders.Origin]
        val hostHeader = call.request.headers[HttpHeaders.Host]
        if (!isOriginAllowed(origin, hostHeader, BuildConfig.DEBUG)) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Origin not allowed"))
            return false
        }
        val provided = extractToken(call.request)
        if (!isValidToken(provided, sessionToken)) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
            return false
        }
        return true
    }

    private fun extractToken(request: ApplicationRequest): String? {
        val authHeader = request.headers[HttpHeaders.Authorization]
        if (!authHeader.isNullOrBlank() && authHeader.startsWith("Bearer ", ignoreCase = true)) {
            return authHeader.substring(7).trim()
        }
        request.headers[TOKEN_HEADER]?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        request.queryParameters[TOKEN_PARAM]?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        request.cookies[TOKEN_COOKIE]?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        return null
    }

    private suspend fun RoutingContext.handlePost(
        block: suspend (String?) -> ReturnData
    ) {
        if (!ensureAuthorized()) return
        WebService.serve()
        try {
            val postData = call.receiveText()
            val returnData = block(postData)
            respondReturnData(returnData)
        } catch (e: Exception) {
            LogUtils.e(TAG, e.stackTraceStr)
            respondReturnData(ReturnData().setErrorMsg(e.localizedMessage ?: e.message ?: "Unknown error"))
        }
    }

    private suspend fun RoutingContext.handleGet(
        block: (Map<String, List<String>>) -> ReturnData?
    ) {
        if (!ensureAuthorized()) return
        WebService.serve()
        try {
            val parameters = call.queryParameters.entries()
                .associate { it.key to it.value }
            val returnData = block(parameters)
            if (returnData != null) {
                respondReturnData(returnData)
            } else {
                call.respond(HttpStatusCode.NotFound)
            }
        } catch (e: Exception) {
            LogUtils.e(TAG, e.stackTraceStr)
            respondReturnData(ReturnData().setErrorMsg(e.localizedMessage ?: e.message ?: "Unknown error"))
        }
    }

    private suspend fun RoutingContext.respondReturnData(returnData: ReturnData) {
        if (returnData.data is Bitmap) {
            val bitmap = returnData.data as Bitmap
            val outputStream = ByteArrayOutputStream()
            withContext(Dispatchers.IO) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            }
            call.respondBytes(outputStream.toByteArray(), ContentType.Image.PNG)
        } else {
            call.respond(returnData)
        }
    }

    companion object {
        private const val TAG = "KtorServer"
        const val TOKEN_PARAM = "token"
        const val TOKEN_HEADER = "X-Legado-Token"
        const val TOKEN_COOKIE = "legado_ws_token"

        fun generateSessionToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun isValidToken(provided: String?, expected: String): Boolean {
            if (provided.isNullOrEmpty() || expected.isEmpty()) return false
            return MessageDigest.isEqual(
                provided.toByteArray(Charsets.UTF_8),
                expected.toByteArray(Charsets.UTF_8)
            )
        }

        internal fun isOriginAllowed(
            origin: String?,
            hostHeader: String?,
            isDebug: Boolean
        ): Boolean {
            if (origin.isNullOrBlank()) return true
            val originHost = runCatching { URI(origin).host?.lowercase() }.getOrNull() ?: return false
            if (isDebug && (originHost == "localhost" || originHost == "127.0.0.1")) {
                return true
            }
            val expectedHost = hostHeader
                ?.substringBeforeLast(':')
                ?.removePrefix("[")
                ?.removeSuffix("]")
                ?.lowercase()
                ?: return false
            return originHost == expectedHost
        }
    }
}
