package io.legado.app.model

import androidx.collection.LruCache
import com.google.gson.reflect.TypeToken
import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.http.NetworkSafety
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.strictOkHttpClient
import io.legado.app.utils.ACache
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isJsonObject
import kotlinx.coroutines.runBlocking
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import splitties.init.appCtx
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.coroutines.CoroutineContext

object SharedJsScope {

    private val cacheFolder by lazy { File(appCtx.cacheDir, "shareJs") }
    private val aCache by lazy { ACache.get(cacheFolder) }

    private val scopeMap = LruCache<String, WeakReference<Scriptable>>(16)

    fun getScope(jsLib: String?, coroutineContext: CoroutineContext?): Scriptable? {
        if (jsLib.isNullOrBlank()) {
            return null
        }
        val key = MD5Utils.md5Encode(jsLib)
        var scope = scopeMap[key]?.get()
        if (scope == null) {
            scope = RhinoScriptEngine.run {
                getRuntimeScope(ScriptBindings())
            }
            if (jsLib.isJsonObject()) {
                val jsMap: Map<String, String> = GSON.fromJson(
                    jsLib,
                    TypeToken.getParameterized(
                        Map::class.java,
                        String::class.java,
                        String::class.java
                    ).type
                )
                jsMap.values.forEach { value ->
                    if (value.isAbsUrl()) {
                        val js = resolveRemoteJsLib(value)
                        RhinoScriptEngine.eval(js, scope, coroutineContext)
                    }
                }
            } else {
                RhinoScriptEngine.eval(jsLib, scope, coroutineContext)
            }
            if (scope is ScriptableObject) {
                /**
                 * 阻止新全局增加（即函数内未用var的隐性全局变量创建）,会直接隐性创建失败,提示变量未定义
                 */
                scope.preventExtensions()
            }
            scopeMap.put(key, WeakReference(scope))
        }
        return scope
    }

    internal fun resolveBuiltinJsLibOrNull(url: String): String? {
        val lower = url.trim().lowercase(Locale.ROOT)
        // Offline JCA-backed CryptoJS shim for common CDN URLs (including discontinued bootcss).
        if (lower.contains("crypto-js") && lower.endsWith(".js")) {
            return BUILTIN_CRYPTO_JS_SHIM
        }
        return null
    }

    private fun resolveRemoteJsLib(url: String): String {
        resolveBuiltinJsLibOrNull(url)?.let { return it }
        NetworkSafety.requirePublicHttpUrl(url, requireHttps = true)
        val fileName = MD5Utils.md5Encode(url)
        var js = aCache.getAsString(fileName)
        if (js == null) {
            js = runBlocking {
                strictOkHttpClient.newCallResponse {
                    url(url)
                }.use { response ->
                    if (!response.isSuccessful) {
                        throw NoStackTraceException("下载jsLib-${url}失败: HTTP ${response.code}")
                    }
                    val bytes = NetworkSafety.readBytesLimited(
                        response.body,
                        NetworkSafety.MAX_JS_LIB_BYTES
                    )
                    bytes.toString(Charsets.UTF_8)
                }
            }
            if (js.isNotBlank()) {
                aCache.put(fileName, js)
            } else {
                throw NoStackTraceException("下载jsLib-${url}失败")
            }
        }
        return js
    }

    fun remove(jsLib: String?) {
        if (jsLib.isNullOrBlank()) {
            return
        }
        if (jsLib.isJsonObject()) {
            val jsMap: Map<String, String> = GSON.fromJson(
                jsLib,
                TypeToken.getParameterized(
                    Map::class.java,
                    String::class.java,
                    String::class.java
                ).type
            )
            jsMap.values.forEach { value ->
                if (value.isAbsUrl()) {
                    val fileName = MD5Utils.md5Encode(value)
                    aCache.remove(fileName)
                }
            }
        }
        val key = MD5Utils.md5Encode(jsLib)
        scopeMap.remove(key)
    }

    /**
     * Minimal, JCA-backed CryptoJS compatibility shim executed strictly inside Rhino's allow-listed
     * sandbox (uses only `javax.crypto.*`, `java.security.*`, `java.util.Base64`, `java.lang.String`).
     * Supports `CryptoJS.enc.{Utf8,Base64,Hex,Latin1}`, `CryptoJS.mode.{CBC,ECB}`,
     * `CryptoJS.pad.{Pkcs7,ZeroPadding,NoPadding}`, `CryptoJS.{AES,DES}.{encrypt,decrypt}`,
     * and `CryptoJS.{MD5,SHA1,SHA256,HmacSHA256}`.
     */
    internal const val BUILTIN_CRYPTO_JS_SHIM: String = """
var CryptoJS = (function() {
  var JString = Packages.java.lang.String;
  var JBase64 = Packages.java.util.Base64;
  var JArrays = Packages.java.util.Arrays;
  var Cipher = Packages.javax.crypto.Cipher;
  var Mac = Packages.javax.crypto.Mac;
  var SecretKeySpec = Packages.javax.crypto.spec.SecretKeySpec;
  var IvParameterSpec = Packages.javax.crypto.spec.IvParameterSpec;
  var MessageDigest = Packages.java.security.MessageDigest;

  function WordArray(bytes) {
    this._bytes = bytes;
    this.sigBytes = bytes ? bytes.length : 0;
  }
  WordArray.prototype.toString = function(encoder) {
    var enc = encoder || encHex;
    return enc.stringify(this);
  };

  function toBytes(v) {
    if (!v) return new JString("").getBytes("UTF-8");
    if (v._bytes) return v._bytes;
    if (typeof v === "string") return new JString(v).getBytes("UTF-8");
    return v;
  }

  function stripZeroPadding(bytes) {
    var end = bytes.length;
    while (end > 0 && bytes[end - 1] === 0) end--;
    return end === bytes.length ? bytes : JArrays.copyOf(bytes, end);
  }

  function addZeroPadding(bytes, blockSize) {
    var rem = bytes.length % blockSize;
    if (rem === 0) return bytes;
    return JArrays.copyOf(bytes, bytes.length + (blockSize - rem));
  }

  function hexToBytes(hex) {
    var clean = String(hex).replace(/\s+/g, "");
    var len = clean.length;
    var out = JArrays.copyOf(new JString("").getBytes("UTF-8"), len / 2);
    for (var i = 0; i < len; i += 2) {
      out[i / 2] = (parseInt(clean.substr(i, 2), 16) << 24) >> 24;
    }
    return out;
  }

  function bytesToHex(bytes) {
    var hex = "0123456789abcdef";
    var out = [];
    for (var i = 0; i < bytes.length; i++) {
      var v = bytes[i] & 0xFF;
      out.push(hex.charAt(v >>> 4), hex.charAt(v & 0x0F));
    }
    return out.join("");
  }

  var encUtf8 = {
    parse: function(str) { return new WordArray(new JString(String(str)).getBytes("UTF-8")); },
    stringify: function(wa) { return String(new JString(toBytes(wa), "UTF-8")); }
  };
  var encLatin1 = {
    parse: function(str) { return new WordArray(new JString(String(str)).getBytes("ISO-8859-1")); },
    stringify: function(wa) { return String(new JString(toBytes(wa), "ISO-8859-1")); }
  };
  var encBase64 = {
    parse: function(str) {
      var clean = String(str).replace(/\s+/g, "");
      while (clean.length % 4 !== 0) clean += "=";
      return new WordArray(JBase64.getDecoder().decode(clean));
    },
    stringify: function(wa) { return String(JBase64.getEncoder().encodeToString(toBytes(wa))); }
  };
  var encHex = {
    parse: function(str) { return new WordArray(hexToBytes(str)); },
    stringify: function(wa) { return bytesToHex(toBytes(wa)); }
  };

  var modes = { CBC: "CBC", ECB: "ECB" };
  var pads = { Pkcs7: "PKCS5Padding", PKCS7: "PKCS5Padding", ZeroPadding: "ZeroPadding", NoPadding: "NoPadding" };

  function makeCipher(alg, blockSize) {
    function run(isEncrypt, input, key, cfg) {
      cfg = cfg || {};
      var mode = cfg.mode || modes.CBC;
      var pad = cfg.padding || pads.Pkcs7;
      var jcaPad = (pad === "ZeroPadding") ? "NoPadding" : pad;
      var cipher = Cipher.getInstance(alg + "/" + mode + "/" + jcaPad);
      var keySpec = new SecretKeySpec(toBytes(key), alg);
      var op = isEncrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE;
      if (mode === "ECB") {
        cipher.init(op, keySpec);
      } else {
        cipher.init(op, keySpec, new IvParameterSpec(toBytes(cfg.iv)));
      }
      var raw = (input && input.ciphertext) ? toBytes(input.ciphertext)
        : (typeof input === "string" && !isEncrypt ? encBase64.parse(input)._bytes : toBytes(input));
      if (isEncrypt && pad === "ZeroPadding") {
        raw = addZeroPadding(raw, blockSize);
      }
      var res = cipher.doFinal(raw);
      if (!isEncrypt && pad === "ZeroPadding") {
        res = stripZeroPadding(res);
      }
      var wa = new WordArray(res);
      if (isEncrypt) {
        return { ciphertext: wa, toString: function(f) { return (f || encBase64).stringify(wa); } };
      }
      return wa;
    }
    return {
      encrypt: function(msg, key, cfg) { return run(true, msg, key, cfg); },
      decrypt: function(ct, key, cfg) { return run(false, ct, key, cfg); }
    };
  }

  function digest(alg, msg) {
    var md = MessageDigest.getInstance(alg);
    return new WordArray(md.digest(toBytes(msg)));
  }

  function hmac(alg, msg, key) {
    var mac = Mac.getInstance(alg);
    mac.init(new SecretKeySpec(toBytes(key), alg));
    return new WordArray(mac.doFinal(toBytes(msg)));
  }

  return {
    enc: { Utf8: encUtf8, Base64: encBase64, Hex: encHex, Latin1: encLatin1 },
    mode: modes,
    pad: pads,
    AES: makeCipher("AES", 16),
    DES: makeCipher("DES", 8),
    MD5: function(m) { return digest("MD5", m); },
    SHA1: function(m) { return digest("SHA-1", m); },
    SHA256: function(m) { return digest("SHA-256", m); },
    HmacSHA256: function(m, k) { return hmac("HmacSHA256", m, k); }
  };
})();
"""

}
