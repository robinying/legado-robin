/*
 * Copyright (c) 2005, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */
package com.script.rhino

import android.os.Build
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.lang.reflect.Member
import java.nio.file.FileSystem
import java.nio.file.Path
import java.util.Collections

/**
 * Prevents untrusted book-source scripts from accessing sensitive JVM/Android/App classes.
 *
 * Defense-in-depth policy:
 * 1. Explicit deny-list blocks high-risk packages/classes (reflection, file I/O, process exec,
 *    Koin DI container, app storage/config/database/cookie internals, threads, raw sockets).
 * 2. Allow-list restricts `Packages.*` / `importPackage` / Java wrapping to vetted standard
 *    crypto, parsing, collection, encoding, Jsoup, Hutool crypto/codec, and safe injected
 *    runtime domain/helper classes.
 * 3. `org.jsoup.Jsoup.connect(url)` is mediated via [connectUrlValidator] to enforce SSRF
 *    protection without breaking book sources that legitimately fetch public pages via Jsoup.
 */
object RhinoClassShutter : ClassShutter {

    /**
     * Optional host-installed SSRF/network guard invoked before `org.jsoup.Jsoup.connect(url)`.
     * Throwing a [SecurityException] blocks the connection.
     */
    @Volatile
    var connectUrlValidator: ((String) -> Unit)? = null

    private val protectedClassNamesMatcher by lazy {
        listOf(
            "java.lang.Class",
            "java.lang.ClassLoader",
            "java.net.URLClassLoader",
            "java.lang.Runtime",
            "java.lang.Process",
            "java.lang.ProcessBuilder",
            "java.lang.ProcessImpl",
            "java.lang.UNIXProcess",
            "java.lang.Thread",
            "java.lang.ThreadGroup",
            "java.lang.SecurityManager",
            "java.lang.Compiler",
            "java.io.File",
            "java.io.FileDescriptor",
            "java.io.FileInputStream",
            "java.io.FileOutputStream",
            "java.io.PrintStream",
            "java.io.FileReader",
            "java.io.FileWriter",
            "java.io.PrintWriter",
            "java.io.UnixFileSystem",
            "java.io.RandomAccessFile",
            "java.io.ObjectInputStream",
            "java.io.ObjectOutputStream",
            "java.security.AccessController",
            "java.security.Policy",
            "java.security.Security",
            "java.nio.file.Paths",
            "java.nio.file.Files",
            "java.nio.file.FileSystems",
            "java.nio.channels",
            "java.util.Formatter",
            "java.util.ServiceLoader",
            "java.util.Scanner",
            "java.util.Properties",
            "java.util.concurrent",
            "java.util.jar",
            "java.util.zip.ZipFile",
            "java.net.URL",
            "java.net.HttpURLConnection",
            "java.net.URLConnection",
            "java.net.Socket",
            "java.net.ServerSocket",
            "java.net.DatagramSocket",
            "java.net.InetAddress",
            "java.net.InetSocketAddress",
            "java.net.Proxy",
            "javax.net",
            "javax.script",
            "javax.naming",
            "javax.management",
            "sun.misc.Unsafe",
            "android.content",
            "android.provider",
            "android.app",
            "android.os",
            "android.webkit",
            "android.security",
            "android.telephony",
            "android.location",
            "android.system",
            "android.database",
            "androidx",

            "org.koin",
            "io.ktor",
            "okhttp3.OkHttpClient",
            "okhttp3.ConnectionPool",
            "okhttp3.Dispatcher",
            "cn.hutool.core.lang.JarClassLoader",
            "cn.hutool.core.lang.Singleton",
            "cn.hutool.core.util.RuntimeUtil",
            "cn.hutool.core.util.ClassLoaderUtil",
            "cn.hutool.core.util.ReflectUtil",
            "cn.hutool.core.util.SerializeUtil",
            "cn.hutool.core.util.ClassUtil",
            "cn.hutool.core.util.ObjectUtil",
            "cn.hutool.core.util.ZipUtil",
            "cn.hutool.core.io",
            "cn.hutool.core.bean",
            "cn.hutool.core.lang.reflect",
            "cn.hutool.core.thread",
            "cn.hutool.http",
            "org.mozilla.javascript.DefiningClassLoader",

            "io.legado.app.App",
            "io.legado.app.data.AppDatabase",
            "io.legado.app.data.AppDatabase_Impl",
            "io.legado.app.data.AppDatabaseKt",
            "io.legado.app.data.dao",
            "io.legado.app.data.repository",
            "io.legado.app.data.security",
            "io.legado.app.data.local",
            "io.legado.app.utils.ContextExtensionsKt",
            "io.legado.app.utils.FileUtils",
            "io.legado.app.utils.ArchiveUtils",
            "io.legado.app.utils.DocumentUtils",
            "io.legado.app.utils.compress",
            "io.legado.app.help.AppWebDav",
            "io.legado.app.help.http.CookieStore",
            "io.legado.app.help.http.HttpHelperKt",
            "io.legado.app.help.http.SSLHelper",
            "io.legado.app.help.config",
            "io.legado.app.help.storage",
            "io.legado.app.help.update",
            "io.legado.app.help.security",
            "io.legado.app.service",
            "io.legado.app.web",
            "io.legado.app.api",
            "io.legado.app.lib",
            "io.legado.app.di",
            "io.legado.app.ui",
            "io.legado.app.feature",
            "splitties",
            "okio",

            "dalvik.system",
            "java.nio.file",
            "java.lang.reflect",
            "java.lang.invoke",
            "com.script",
            "org.mozilla",
            "sun.misc",
            "sun.reflect",
            "sun.nio.ch",
            "sun.nio.fs",
            "sun.net",
            "sun.instrument",
            "sun.management",
            "sun.invoke",
            "libcore",
        ).let { ClassNameMatcher(it) }
    }

    /**
     * Allow-list of packages and exact classes permitted for script class resolution & wrapping.
     * Any class not explicitly matched here is rejected even if absent from the deny-list.
     */
    private val allowedClassNamesMatcher by lazy {
        listOf(
            // Safe java.lang primitives, text, math, exceptions, and guarded System
            "java.lang.String",
            "java.lang.StringBuilder",
            "java.lang.StringBuffer",
            "java.lang.CharSequence",
            "java.lang.Character",
            "java.lang.Boolean",
            "java.lang.Byte",
            "java.lang.Short",
            "java.lang.Integer",
            "java.lang.Long",
            "java.lang.Float",
            "java.lang.Double",
            "java.lang.Number",
            "java.lang.Math",
            "java.lang.StrictMath",
            "java.lang.Object",
            "java.lang.Comparable",
            "java.lang.Iterable",
            "java.lang.Enum",
            "java.lang.Throwable",
            "java.lang.Exception",
            "java.lang.RuntimeException",
            "java.lang.IllegalArgumentException",
            "java.lang.IllegalStateException",
            "java.lang.IndexOutOfBoundsException",
            "java.lang.NullPointerException",
            "java.lang.NumberFormatException",
            "java.lang.UnsupportedOperationException",
            "java.lang.System",

            // Safe java.util collections, Base64, regex, dates, and streaming zip/gzip
            "java.util.Base64",
            "java.util.Arrays",
            "java.util.ArrayList",
            "java.util.LinkedList",
            "java.util.Vector",
            "java.util.Stack",
            "java.util.HashMap",
            "java.util.LinkedHashMap",
            "java.util.TreeMap",
            "java.util.HashSet",
            "java.util.LinkedHashSet",
            "java.util.TreeSet",
            "java.util.Collections",
            "java.util.Comparator",
            "java.util.Date",
            "java.util.Calendar",
            "java.util.GregorianCalendar",
            "java.util.Locale",
            "java.util.TimeZone",
            "java.util.SimpleTimeZone",
            "java.util.UUID",
            "java.util.Random",
            "java.util.Objects",
            "java.util.Optional",
            "java.util.StringTokenizer",
            "java.util.AbstractMap",
            "java.util.AbstractList",
            "java.util.AbstractSet",
            "java.util.AbstractCollection",
            "java.util.Map",
            "java.util.List",
            "java.util.Set",
            "java.util.Collection",
            "java.util.Iterator",
            "java.util.ListIterator",
            "java.util.Enumeration",
            "java.util.regex",
            "java.util.function",
            "java.util.stream",
            "java.util.zip.CRC32",
            "java.util.zip.Adler32",
            "java.util.zip.Deflater",
            "java.util.zip.Inflater",
            "java.util.zip.DeflaterOutputStream",
            "java.util.zip.InflaterInputStream",
            "java.util.zip.GZIPInputStream",
            "java.util.zip.GZIPOutputStream",
            "java.util.zip.ZipInputStream",
            "java.util.zip.ZipOutputStream",
            "java.util.zip.ZipEntry",

            // Math, text, time, charset & memory-only NIO buffers
            "java.math",
            "java.text",
            "java.time",
            "java.nio.charset",
            "java.nio.ByteBuffer",
            "java.nio.CharBuffer",
            "java.nio.ByteOrder",
            "java.nio.Buffer",

            // Memory-only java.io streams (no filesystem / descriptor / serialization classes)
            "java.io.ByteArrayInputStream",
            "java.io.ByteArrayOutputStream",
            "java.io.StringReader",
            "java.io.StringWriter",
            "java.io.BufferedReader",
            "java.io.InputStreamReader",
            "java.io.OutputStreamWriter",
            "java.io.InputStream",
            "java.io.OutputStream",
            "java.io.Reader",
            "java.io.Writer",
            "java.io.IOException",
            "java.io.UnsupportedEncodingException",
            "java.io.Closeable",
            "java.io.Flushable",
            "java.io.Serializable",

            // JCA Cryptography & Encoding
            "javax.crypto",
            "java.security.MessageDigest",
            "java.security.KeyFactory",
            "java.security.KeyPairGenerator",
            "java.security.Signature",
            "java.security.SecureRandom",
            "java.security.Key",
            "java.security.PublicKey",
            "java.security.PrivateKey",
            "java.security.KeyPair",
            "java.security.AlgorithmParameters",
            "java.security.GeneralSecurityException",
            "java.security.NoSuchAlgorithmException",
            "java.security.InvalidKeyException",
            "java.security.interfaces",
            "java.security.spec",

            // Safe URL encoding/parsing only (no URL/Socket/HttpURLConnection)
            "java.net.URLEncoder",
            "java.net.URLDecoder",
            "java.net.URI",

            // Android safe encoding/text utilities
            "android.util.Base64",
            "android.text.Html",
            "android.text.TextUtils",
            "android.net.Uri",

            // Jsoup & JSON parsing
            "org.jsoup",
            "org.json",
            "com.google.gson.JsonElement",
            "com.google.gson.JsonObject",
            "com.google.gson.JsonArray",
            "com.google.gson.JsonPrimitive",
            "com.google.gson.JsonNull",
            "com.google.gson.internal.LinkedTreeMap",

            // Hutool crypto & codec subset only (per AGENTS.md book-source compatibility baseline)
            "cn.hutool.crypto",
            "cn.hutool.core.codec",
            "cn.hutool.core.util.HexUtil",
            "cn.hutool.core.util.CharsetUtil",
            "cn.hutool.core.util.StrUtil",
            "cn.hutool.core.util.URLUtil",
            "cn.hutool.core.util.RandomUtil",
            "cn.hutool.core.date",
            "cn.hutool.core.convert",
            "cn.hutool.core.text",

            // Kotlin stdlib safe types
            "kotlin.collections",
            "kotlin.text",
            "kotlin.ranges",
            "kotlin.Pair",
            "kotlin.Triple",
            "kotlin.Unit",
            "kotlin.UByte",
            "kotlin.UInt",
            "kotlin.ULong",
            "kotlin.UShort",
            "kotlin.jvm.internal",

            // HTTP value objects returned by StrResponse / AnalyzeUrl (not OkHttpClient)
            "okhttp3.Headers",
            "okhttp3.HttpUrl",
            "okhttp3.MediaType",
            "okhttp3.Response",
            "okhttp3.Request",

            // JCA provider implementation classes returned by KeyFactory/Cipher/Signature/Charset
            // (static/constructor lookup via Packages.* is still blocked in blockedStaticClassPrefixes)
            "com.android.org.conscrypt",
            "com.android.org.bouncycastle",
            "com.android.icu.charset",
            "sun.security.rsa",
            "sun.security.ec",
            "sun.security.provider",
            "sun.security.pkcs",
            "sun.security.x509",
            "sun.nio.cs",

            // Injected Legado rule/domain runtime objects (static class access blocked in wrapJavaClass)
            "io.legado.app.model.analyzeRule",
            "io.legado.app.data.entities",
            "io.legado.app.help.JsExtensions",
            "io.legado.app.help.JsEncodeUtils",
            "io.legado.app.help.CacheManager",
            "io.legado.app.help.http.StrResponse",
            "io.legado.app.help.http.ScopedCookieStore",
            "io.legado.app.help.http.api.CookieManagerInterface",
            "io.legado.app.help.crypto",
            "io.legado.app.utils.JsURL",
            "io.legado.app.utils.MD5Utils",
            "io.legado.app.utils.EncoderUtils",
            "io.legado.app.utils.ChineseUtils",
            "io.legado.app.utils.StringUtils",
            "io.legado.app.utils.HtmlFormatter",
            "io.legado.app.exception",
        ).let { ClassNameMatcher(it) }
    }

    /**
     * Static/constructor access to app classes via `Packages.io.legado.app.*` is blocked;
     * scripts receive safe bound instances via Rhino `bindings` (`java`, `source`, `book`, `cookie`, `cache`).
     */
    private val blockedStaticClassPrefixes = listOf(
        "io.legado.app.",
        "okhttp3.",
        "com.android.org.",
        "com.android.icu.",
        "sun.",
    )

    private val systemClassProtectedName by lazy {
        Collections.unmodifiableSet(
            hashSetOf(
                "load",
                "loadLibrary",
                "exit",
                "getenv",
                "getProperties",
                "getProperty",
                "setProperty",
                "setProperties",
                "clearProperty",
                "setSecurityManager",
                "console",
                "runFinalization",
            )
        )
    }

    private val protectedClasses by lazy {
        arrayOf(
            ClassLoader::class.java,
            Class::class.java,
            Member::class.java,
            Context::class.java,
            ObjectInputStream::class.java,
            ObjectOutputStream::class.java,
            Thread::class.java,
            Process::class.java,
            ProcessBuilder::class.java,
            okio.FileSystem::class.java,
            okio.FileHandle::class.java,
            okio.Path::class.java,
            android.content.Context::class.java,
        ) + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            arrayOf(FileSystem::class.java, Path::class.java)
        } else {
            emptyArray()
        }
    }

    fun visibleToScripts(obj: Any): Boolean {
        when (obj) {
            is ClassLoader,
            is Class<*>,
            is Member,
            is Context,
            is ObjectInputStream,
            is ObjectOutputStream,
            is Thread,
            is Process,
            is ProcessBuilder,
            is okio.FileSystem,
            is okio.FileHandle,
            is okio.Path,
            is android.content.Context -> return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            when (obj) {
                is FileSystem,
                is Path -> return false
            }
        }
        // Already-instantiated JCA/Charset/Collection provider implementation objects returned by
        // allow-listed APIs (e.g. Android Conscrypt OpenSSLRSAPrivateKey, BouncyCastle, ICU Charset)
        // are safe to wrap even though their internal provider package names are not exposed via Packages.*.
        when (obj) {
            is java.security.Key,
            is java.security.KeyPair,
            is java.security.Signature,
            is java.security.MessageDigest,
            is java.security.KeyFactory,
            is java.security.KeyPairGenerator,
            is java.security.AlgorithmParameters,
            is javax.crypto.Cipher,
            is javax.crypto.Mac,
            is javax.crypto.SecretKeyFactory,
            is javax.crypto.KeyGenerator,
            is java.nio.charset.Charset,
            is java.util.Base64.Encoder,
            is java.util.Base64.Decoder,
            is java.util.regex.Matcher,
            is java.util.regex.Pattern,
            is Collection<*>,
            is Map<*, *>,
            is Map.Entry<*, *>,
            is Iterator<*> -> return true
        }
        return visibleToScripts(obj.javaClass.name)
    }

    fun visibleToScripts(clazz: Class<*>): Boolean {
        protectedClasses.forEach {
            if (it.isAssignableFrom(clazz)) {
                return false
            }
        }
        val name = clazz.name
        if (blockedStaticClassPrefixes.any { name.startsWith(it) }) {
            return false
        }
        return visibleToScripts(name)
    }

    fun wrapJavaClass(scope: Scriptable, javaClass: Class<*>): Scriptable {
        return when (javaClass.name) {
            System::class.java.name -> {
                ProtectedNativeJavaClass(scope, javaClass, systemClassProtectedName)
            }

            "org.jsoup.Jsoup" -> {
                GuardedJsoupNativeJavaClass(scope, javaClass)
            }

            else -> ProtectedNativeJavaClass(scope, javaClass)
        }
    }

    override fun visibleToScripts(fullClassName: String): Boolean {
        val normalized = normalizeClassName(fullClassName) ?: return true
        if (protectedClassNamesMatcher.match(normalized)) {
            return false
        }
        // Match inner classes (e.g. java.util.Base64$Decoder, org.jsoup.helper.HttpConnection$Response)
        val outerName = normalized.substringBefore('$')
        if (protectedClassNamesMatcher.match(outerName)) {
            return false
        }
        return allowedClassNamesMatcher.match(normalized) || allowedClassNamesMatcher.match(outerName)
    }

    /**
     * Unwraps JVM array descriptors (e.g. `[B` -> primitive -> null/safe, `[Ljava.lang.String;` -> `java.lang.String`).
     */
    private fun normalizeClassName(rawName: String): String? {
        if (!rawName.startsWith("[")) return rawName
        var i = 0
        while (i < rawName.length && rawName[i] == '[') i++
        if (i >= rawName.length) return null
        return when (rawName[i]) {
            'B', 'C', 'D', 'F', 'I', 'J', 'S', 'Z' -> null
            'L' -> rawName.substring(i + 1).removeSuffix(";")
            else -> rawName
        }
    }

    /**
     * Wraps `org.jsoup.Jsoup` so `Jsoup.connect(url)` is validated against SSRF rules before
     * opening a connection, while `Jsoup.parse(...)` and all other safe methods remain untouched.
     */
    private class GuardedJsoupNativeJavaClass(
        scope: Scriptable,
        private val jsoupClass: Class<*>
    ) : ProtectedNativeJavaClass(scope, jsoupClass) {

        private val guardedConnect by lazy {
            object : BaseFunction() {
                override fun call(
                    cx: Context,
                    scope: Scriptable,
                    thisObj: Scriptable?,
                    args: Array<out Any?>
                ): Any? {
                    val url = args.firstOrNull()?.toString()
                        ?: throw IllegalArgumentException("Jsoup.connect requires a URL")
                    connectUrlValidator?.invoke(url)
                    val connectMethod = jsoupClass.getMethod("connect", String::class.java)
                    val connection = connectMethod.invoke(null, url)
                    return cx.wrapFactory.wrap(cx, scope, connection, connection.javaClass)
                }
            }
        }

        override fun get(name: String, start: Scriptable?): Any? {
            if (name == "connect") {
                return guardedConnect
            }
            return super.get(name, start)
        }
    }

}
