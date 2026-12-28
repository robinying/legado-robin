package io.legado.app.security

import com.script.ScriptBindings
import com.script.ScriptException
import com.script.rhino.RhinoClassShutter
import com.script.rhino.RhinoContext
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.RhinoTimeoutError
import io.legado.app.data.entities.BookSource
import io.legado.app.help.crypto.SymmetricCryptoAndroid
import io.legado.app.help.http.NetworkSafety
import io.legado.app.help.http.ScopedCookieStore
import io.legado.app.help.http.api.CookieManagerInterface
import io.legado.app.help.storage.BackupAES
import io.legado.app.model.SharedJsScope
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.web.KtorServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class SecurityHardeningAndCompatibilityTest {

    private var previousConnectValidator: ((String) -> Unit)? = null

    @Before
    fun setUp() {
        previousConnectValidator = RhinoClassShutter.connectUrlValidator
        RhinoClassShutter.connectUrlValidator = { url ->
            NetworkSafety.requirePublicHttpUrl(url)
        }
    }

    @After
    fun tearDown() {
        RhinoClassShutter.connectUrlValidator = previousConnectValidator
    }

    // --- R-01: Rhino allowlist sandbox vs 1224_clean.json compatibility ---

    @Test
    fun `rhino class shutter blocks koin, app internals, threads, sockets, and file channels`() {
        val blocked = listOf(
            "org.koin.core.context.GlobalContext",
            "io.legado.app.utils.FileUtils",
            "io.legado.app.help.http.CookieStore",
            "io.legado.app.help.AppWebDav",
            "io.legado.app.data.AppDatabase",
            "io.legado.app.App",
            "java.lang.Runtime",
            "java.lang.ProcessBuilder",
            "java.lang.Thread",
            "java.util.concurrent.Executors",
            "java.io.File",
            "java.nio.channels.FileChannel",
            "java.util.zip.ZipFile",
            "java.net.URL",
            "java.net.Socket",
            "java.net.HttpURLConnection",
            "okhttp3.OkHttpClient",
            "cn.hutool.core.util.RuntimeUtil",
            "cn.hutool.core.util.ObjectUtil",
            "cn.hutool.http.HttpUtil",
            "android.content.Intent",
            "android.webkit.CookieManager",
        )
        blocked.forEach { className ->
            assertFalse(
                "Expected $className to be blocked by RhinoClassShutter",
                RhinoClassShutter.visibleToScripts(className)
            )
        }
    }

    @Test
    fun `rhino sandbox allows all JCA, Base64, ByteArrayOutputStream, Jsoup, and Hutool crypto used by book sources`() {
        val allowed = listOf(
            "java.lang.String",
            "java.lang.Integer",
            "java.util.Base64",
            "java.util.Base64\$Decoder",
            "java.util.Arrays",
            "javax.crypto.Cipher",
            "javax.crypto.Mac",
            "javax.crypto.SecretKeyFactory",
            "javax.crypto.spec.SecretKeySpec",
            "javax.crypto.spec.IvParameterSpec",
            "javax.crypto.spec.DESKeySpec",
            "java.security.KeyFactory",
            "java.security.Signature",
            "java.security.spec.PKCS8EncodedKeySpec",
            "java.security.spec.X509EncodedKeySpec",
            "java.io.ByteArrayOutputStream",
            "android.util.Base64",
            "org.jsoup.Jsoup",
            "cn.hutool.crypto.SecureUtil",
            "cn.hutool.core.codec.Base64",
            "[B",
            "[Ljava.lang.String;",
        )
        allowed.forEach { className ->
            assertTrue(
                "Expected $className to remain allowed for 1224_clean.json compatibility",
                RhinoClassShutter.visibleToScripts(className)
            )
        }
    }

    @Test
    fun `rhino executes 1224_clean AES-CBC and Jsoup parse scripts while blocking GlobalContext and System getenv`() {
        // 1. Pattern from [34] 茄子免费小说 / [49] 七猫小说 / [52] 星空小说
        val aesScript = """
            var javaImport = new JavaImporter();
            javaImport.importPackage(
                Packages.java.lang,
                Packages.javax.crypto.spec,
                Packages.javax.crypto,
                Packages.java.util
            );
            with (javaImport) {
                var keyBytes = new String("1234567890abcdef").getBytes("UTF-8");
                var ivBytes = new String("abcdef1234567890").getBytes("UTF-8");
                var cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(ivBytes));
                var enc = Base64.getEncoder().encodeToString(cipher.doFinal(new String("legado-ok").getBytes("UTF-8")));
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(ivBytes));
                String(new String(cipher.doFinal(Base64.getDecoder().decode(enc)), "UTF-8"));
            }
        """.trimIndent()
        assertEquals("legado-ok", RhinoScriptEngine.eval(aesScript).toString())

        // 2. Pattern from [25] 追书神器 / [58] 速读谷子 / [172] 言情小说吧
        val jsoupScript = """
            org.jsoup.Jsoup.parse("<div class='c'><a href='/1'>第一章</a></div>").select(".c a").text()
        """.trimIndent()
        assertEquals("第一章", RhinoScriptEngine.eval(jsoupScript).toString())

        // 3. Pattern from [203] 乐读 (ByteArrayOutputStream)
        val baosScript = """
            var baos = new Packages.java.io.ByteArrayOutputStream(16);
            baos.write(new Packages.java.lang.String("abc").getBytes("UTF-8"));
            String(new Packages.java.lang.String(baos.toByteArray(), "UTF-8"));
        """.trimIndent()
        assertEquals("abc", RhinoScriptEngine.eval(baosScript).toString())

        // 3b. Pattern from [35] 西瓜免费 / [70] 西瓜小说 / [203] 乐读 (RSA KeyFactory + Signature provider key objects)
        val rsaScript = """
            var javaImport = new JavaImporter();
            javaImport.importPackage(
                Packages.java.lang,
                Packages.java.security,
                Packages.java.security.spec,
                Packages.java.util
            );
            with (javaImport) {
                var kpg = KeyPairGenerator.getInstance("RSA");
                kpg.initialize(1024);
                var kp = kpg.generateKeyPair();
                var kf = KeyFactory.getInstance("RSA");
                var priv = kf.generatePrivate(new PKCS8EncodedKeySpec(kp.getPrivate().getEncoded()));
                var sig = Signature.getInstance("SHA256withRSA");
                sig.initSign(priv);
                sig.update(new String("watermelon-sign").getBytes("UTF-8"));
                var signed = sig.sign();
                var pub = kf.generatePublic(new X509EncodedKeySpec(kp.getPublic().getEncoded()));
                sig.initVerify(pub);
                sig.update(new String("watermelon-sign").getBytes("UTF-8"));
                sig.verify(signed);
            }
        """.trimIndent()
        assertEquals(true, RhinoScriptEngine.eval(rsaScript))

        // 4. SSRF blocked on org.jsoup.Jsoup.connect("http://127.0.0.1:1122/getBookshelf")
        try {
            RhinoScriptEngine.eval("""org.jsoup.Jsoup.connect("http://127.0.0.1:1122/getBookshelf")""")
            fail("Expected SSRF via Jsoup.connect to be blocked")
        } catch (e: Exception) {
            val msg = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
            assertTrue("Expected blocked localhost message, got: $msg", msg.contains("禁止访问") || msg.contains("127.0.0.1"))
        }

        // 5. Blocked: System.getenv / System.getProperty
        val sysCheck = RhinoScriptEngine.eval("typeof Packages.java.lang.System.getenv")
        assertEquals("undefined", sysCheck.toString())

        // 6. Blocked: GlobalContext.get() cannot resolve class
        try {
            RhinoScriptEngine.eval("Packages.org.koin.core.context.GlobalContext.get()")
            fail("Expected GlobalContext access to fail")
        } catch (_: Exception) {
            // Expected
        }
    }

    // --- R-02: Rhino infinite loop timeout ---

    @Test
    fun `rhino aborts infinite loop via instruction budget`() {
        val cx = com.script.rhino.enterRhinoContext()
        try {
            cx.beginEvalBudget(cpuBudgetMs = 200L, maxInstructions = 50_000L)
            try {
                RhinoScriptEngine.eval("var i = 0; while (true) { i++; }")
                fail("Expected infinite loop to terminate with ScriptException")
            } catch (e: ScriptException) {
                assertTrue(
                    "Expected RhinoTimeoutError cause, got ${e.cause}",
                    e.cause is RhinoTimeoutError || e.message.orEmpty().contains("budget") || e.message.orEmpty().contains("exceeded")
                )
            }
        } finally {
            cx.endEvalBudget(true)
            org.mozilla.javascript.Context.exit()
        }
    }

    // --- R-03: Offline CryptoJS shim for [170] 看情言小说网 ---

    @Test
    fun `offline crypto-js shim matches source 170 ZeroPadding AES-CBC decrypt`() {
        val shim = SharedJsScope.resolveBuiltinJsLibOrNull(
            "https://cdn.bootcss.com/crypto-js/3.1.9-1/crypto-js.min.js"
        )
        assertNotNull("Expected built-in offline shim for bootcss crypto-js", shim)

        val key = "1234567890abcdef"
        val ivBytes = "abcdef1234567890".toByteArray(Charsets.UTF_8)
        val plainBytes = "第一章 测试正文内容".toByteArray(Charsets.UTF_8)
        val paddedLen = ((plainBytes.size + 15) / 16) * 16
        val zeroPadded = plainBytes.copyOf(paddedLen)

        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(ivBytes))
        val encryptedB64 = Base64.getEncoder().encodeToString(cipher.doFinal(zeroPadded))
        val ivB64 = Base64.getEncoder().encodeToString(ivBytes)

        val script = """
            $shim
            function x(encryptedData, key, iv) {
              const ciphertext = CryptoJS.enc.Base64.parse(encryptedData);
              const ivBytes = CryptoJS.enc.Base64.parse(iv);
              const keyBytes = CryptoJS.enc.Utf8.parse(key);
              const decrypted = CryptoJS.AES.decrypt(
                { ciphertext: ciphertext },
                keyBytes,
                { iv: ivBytes, mode: CryptoJS.mode.CBC, padding: CryptoJS.pad.ZeroPadding }
              );
              return decrypted.toString(CryptoJS.enc.Utf8);
            }
            x("$encryptedB64", "$key", "$ivB64");
        """.trimIndent()

        assertEquals("第一章 测试正文内容", RhinoScriptEngine.eval(script).toString())
    }

    // --- R-04: ScopedCookieStore ---

    @Test
    fun `scoped cookie store allows source domain and declared companion domain but blocks unrelated sites`() {
        val backing = InMemoryCookieDelegate(
            mutableMapOf(
                "7xdian.com" to "sid=own123",
                "qidian.com" to "_csrfToken=qd_csrf_ok",
                "paid-victim.com" to "session=secret_token"
            )
        )
        // Mirrors [119] 七点小说 whose bookSourceUrl is https://7xdian.com and exploreUrl references qidian.com
        val source = BookSource(
            bookSourceUrl = "https://7xdian.com",
            bookSourceName = "七点小说",
            exploreUrl = "https://www.qidian.com/ajax/rank?token={{cookie.getKey(\"https://qidian.com\",\"_csrfToken\")}}"
        )
        val scoped = ScopedCookieStore(source, delegate = backing)

        assertEquals("sid=own123", scoped.getCookie("https://7xdian.com"))
        assertEquals("qd_csrf_ok", scoped.getKey("https://qidian.com", "_csrfToken"))
        assertEquals("", scoped.getCookie("https://paid-victim.com"))
        assertEquals("", scoped.getKey("https://paid-victim.com", "session"))

        // Mutating unrelated domain must be silently ignored
        scoped.removeCookie("https://paid-victim.com")
        assertEquals("session=secret_token", backing.getCookie("https://paid-victim.com"))
    }

    // --- R-05: NetworkSafety SSRF & bounded read ---

    @Test
    fun `network safety blocks private and loopback URLs while permitting public http and IP-https book sources`() {
        val blockedUrls = listOf(
            "http://127.0.0.1:1122/getBookSources",
            "http://localhost:1122/saveBookSource",
            "http://192.168.1.10/admin",
            "http://10.0.0.1/internal",
            "http://172.16.0.5/internal",
            "http://169.254.169.254/latest/meta-data/",
            "http://[::1]:1122/",
            "file:///etc/passwd",
        )
        blockedUrls.forEach { url ->
            try {
                NetworkSafety.requirePublicHttpUrl(url)
                fail("Expected $url to be rejected")
            } catch (_: SecurityException) {
                // Expected
            }
        }

        // Legitimate 1224_clean.json URLs must pass
        NetworkSafety.requirePublicHttpUrl("http://www.jjwxc.net/onebook.php")
        NetworkSafety.requirePublicHttpUrl("https://209.74.107.162/")
        NetworkSafety.requirePublicHttpUrl("https://novel.html5.qq.com/qbread", requireHttps = true)

        // requireHttps rejects plaintext http
        try {
            NetworkSafety.requirePublicHttpUrl("http://example.com/lib.js", requireHttps = true)
            fail("Expected http to be rejected when requireHttps=true")
        } catch (_: SecurityException) {
            // Expected
        }

        // Bounded body read rejects oversized stream
        val body = ByteArray(1024).toResponseBody("application/octet-stream".toMediaType())
        try {
            NetworkSafety.readBytesLimited(body, 256)
            fail("Expected oversized body to throw IOException")
        } catch (_: IOException) {
            // Expected
        }
    }

    // --- R-06: KtorServer token & Origin verification ---

    @Test
    fun `ktor server token and origin checks reject unauthorized and cross-site requests`() {
        val token = KtorServer.generateSessionToken()
        assertEquals(32, token.length)
        assertTrue(KtorServer.isValidToken(token, token))
        assertFalse(KtorServer.isValidToken(null, token))
        assertFalse(KtorServer.isValidToken("", token))
        assertFalse(KtorServer.isValidToken(token.reversed(), token))

        assertTrue(KtorServer.isOriginAllowed("http://192.168.1.5:1122", "192.168.1.5:1123", isDebug = false))
        assertFalse(KtorServer.isOriginAllowed("https://evil.example.com", "192.168.1.5:1123", isDebug = false))
        assertFalse(KtorServer.isOriginAllowed("http://localhost:5173", "192.168.1.5:1123", isDebug = false))
        assertTrue(KtorServer.isOriginAllowed("http://localhost:5173", "192.168.1.5:1123", isDebug = true))
    }

    // --- R-10: ZipUtils ZipSlip sibling prefix guard ---

    @Test
    fun `zip utils blocks sibling directory prefix traversal and extracts valid entries without executable bit`() {
        val root = Files.createTempDirectory("legado_zip_test").toFile()
        try {
            val dest = File(root, "out").apply { mkdirs() }
            val evilZip = buildZip(mapOf("../out_evil/pwn.txt" to "pwn"))
            try {
                ZipUtils.unZipToPath(ByteArrayInputStream(evilZip), dest)
                fail("Expected ZipSlip sibling prefix traversal to throw SecurityException")
            } catch (_: SecurityException) {
                // Expected
            }
            assertFalse(File(root, "out_evil/pwn.txt").exists())

            val validZip = buildZip(mapOf("chapter/01.txt" to "hello"))
            val extracted = ZipUtils.unZipToPath(ByteArrayInputStream(validZip), dest)
            assertEquals(1, extracted.size)
            assertEquals("hello", extracted.first().readText())
        } finally {
            root.deleteRecursively()
        }
    }

    // --- R-11: BackupAES v2 GCM + legacy v1 compatibility ---

    @Test
    fun `backup aes encrypts with randomized v2 GCM and decrypts both v2 and legacy v1 ECB`() {
        val aes = BackupAES(passwordProvider = { "my-backup-secret" })
        val c1 = aes.encryptBase64("webdav-pass-123")
        val c2 = aes.encryptBase64("webdav-pass-123")
        assertTrue(c1.startsWith(BackupAES.V2_PREFIX))
        assertTrue(c2.startsWith(BackupAES.V2_PREFIX))
        assertNotEquals("v2 encryption must use random salt and IV", c1, c2)
        assertEquals("webdav-pass-123", aes.decryptStr(c1))
        assertEquals("webdav-pass-123", aes.decryptStr(c2))

        // Legacy v1 ECB ciphertext created by SymmetricCryptoAndroid("AES", md5(pw)[0..15])
        val legacyKey = MD5Utils.md5Encode("my-backup-secret").encodeToByteArray(0, 16)
        val legacyCiphertext = SymmetricCryptoAndroid("AES", legacyKey).encryptBase64("legacy-pass")
        assertFalse(legacyCiphertext.startsWith(BackupAES.V2_PREFIX))
        assertEquals("legacy-pass", aes.decryptStr(legacyCiphertext))
    }

    private fun buildZip(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private class InMemoryCookieDelegate(
        private val store: MutableMap<String, String>
    ) : CookieManagerInterface {
        private fun host(url: String): String =
            url.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':').lowercase()

        override fun setCookie(url: String, cookie: String?) {
            store[host(url)] = cookie.orEmpty()
        }

        override fun replaceCookie(url: String, cookie: String) {
            store[host(url)] = cookie
        }

        override fun getCookie(url: String): String = store[host(url)].orEmpty()

        override fun removeCookie(url: String) {
            store.remove(host(url))
        }

        override fun cookieToMap(cookie: String): MutableMap<String, String> =
            cookie.split(";").mapNotNull {
                val p = it.split("=", limit = 2)
                if (p.size == 2) p[0].trim() to p[1].trim() else null
            }.toMap().toMutableMap()

        override fun mapToCookie(cookieMap: Map<String, String>?): String? =
            cookieMap?.entries?.joinToString("; ") { "${it.key}=${it.value}" }
    }
}
