package io.legado.app.help.http

import androidx.annotation.Keep
import androidx.collection.LruCache
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.legado.app.help.http.api.CookieManagerInterface
import io.legado.app.utils.NetworkUtils

/**
 * Source-scoped wrapper over [CookieStore] injected into Rhino scripts as `cookie`.
 *
 * Allows a book/RSS source to read/write cookies belonging to:
 * 1. Its own `bookSourceUrl` / `sourceUrl` eTLD+1 domain,
 * 2. Any domain explicitly referenced in the source's own rule definitions (so legitimate
 *    cross-subdomain/companion-domain sources such as reading `qidian.com` `_csrfToken` from
 *    a rule targeting `qidian.com` keep working seamlessly),
 * 3. Any domain visited during the current rule evaluation.
 *
 * Blocks cross-source cookie theft for unrelated third-party sites and does not expose `clear()`.
 */
@Keep
@Suppress("unused")
class ScopedCookieStore(
    private val source: BaseSource?,
    private val delegate: CookieManagerInterface = CookieStore
) : CookieManagerInterface {

    private val dynamicDomains = hashSetOf<String>()

    private val allowedStaticDomains: Set<String> by lazy {
        val current = source ?: return@lazy emptySet()
        val key = current.getKey()
        domainCache[key]?.let { return@lazy it }
        buildAllowedDomains(current).also { domains ->
            domainCache.put(key, domains)
        }
    }

    fun recordVisitedUrl(url: String?) {
        if (url.isNullOrBlank()) return
        val domain = extractSubDomain(url)
        if (domain.isNotEmpty()) {
            dynamicDomains.add(domain)
        }
    }

    fun isDomainAllowed(url: String): Boolean {
        if (source == null) return true
        val targetDomain = extractSubDomain(url)
        if (targetDomain.isEmpty()) return false
        if (targetDomain in dynamicDomains || targetDomain in allowedStaticDomains) {
            return true
        }
        return allowedStaticDomains.any { allowed ->
            targetDomain.endsWith(".$allowed") || allowed.endsWith(".$targetDomain")
        }
    }

    override fun setCookie(url: String, cookie: String?) {
        if (!isDomainAllowed(url)) return
        delegate.setCookie(url, cookie)
    }

    override fun replaceCookie(url: String, cookie: String) {
        if (!isDomainAllowed(url)) return
        delegate.replaceCookie(url, cookie)
    }

    override fun getCookie(url: String): String {
        if (!isDomainAllowed(url)) return ""
        return delegate.getCookie(url)
    }

    fun getKey(url: String, key: String): String {
        if (!isDomainAllowed(url)) return ""
        return if (delegate === CookieStore) {
            CookieStore.getKey(url, key)
        } else {
            delegate.cookieToMap(delegate.getCookie(url))[key].orEmpty()
        }
    }

    override fun removeCookie(url: String) {
        if (!isDomainAllowed(url)) return
        delegate.removeCookie(url)
    }

    override fun cookieToMap(cookie: String): MutableMap<String, String> {
        return delegate.cookieToMap(cookie)
    }

    override fun mapToCookie(cookieMap: Map<String, String>?): String? {
        return delegate.mapToCookie(cookieMap)
    }

    companion object {
        private val URL_REGEX = Regex("""https?://[^\s"'<>\\,)\]}]+""", RegexOption.IGNORE_CASE)
        private val domainCache = LruCache<String, Set<String>>(256)

        internal fun buildAllowedDomains(source: BaseSource): Set<String> {
            val domains = hashSetOf<String>()
            fun collect(text: String?) {
                if (text.isNullOrBlank()) return
                URL_REGEX.findAll(text).forEach { match ->
                    val domain = extractSubDomain(match.value)
                    if (domain.isNotEmpty()) {
                        domains.add(domain)
                    }
                }
            }
            val keyDomain = extractSubDomain(source.getKey())
            if (keyDomain.isNotEmpty()) domains.add(keyDomain)
            collect(source.getKey())
            collect(source.loginUrl)
            collect(source.header)
            collect(source.jsLib)
            when (source) {
                is BookSource -> {
                    collect(source.loginCheckJs)
                    collect(source.bookSourceComment)
                    collect(source.searchUrl)
                    collect(source.exploreUrl)
                    collect(source.bookUrlPattern)
                    source.ruleSearch?.let {
                        collect(it.bookUrl)
                        collect(it.bookList)
                        collect(it.checkKeyWord)
                    }
                    source.ruleExplore?.let {
                        collect(it.bookUrl)
                        collect(it.bookList)
                    }
                    source.ruleBookInfo?.let {
                        collect(it.init)
                        collect(it.tocUrl)
                    }
                    source.ruleToc?.let {
                        collect(it.chapterList)
                        collect(it.chapterUrl)
                        collect(it.nextTocUrl)
                    }
                    source.ruleContent?.let {
                        collect(it.content)
                        collect(it.nextContentUrl)
                        collect(it.webJs)
                    }
                }

                is RssSource -> {
                    collect(source.sourceComment)
                    collect(source.sortUrl)
                    collect(source.ruleArticles)
                    collect(source.ruleNextPage)
                    collect(source.ruleContent)
                }
            }
            return domains
        }

        private fun extractSubDomain(url: String): String {
            return runCatching {
                NetworkUtils.getSubDomain(url).lowercase()
            }.getOrDefault("")
        }
    }
}
