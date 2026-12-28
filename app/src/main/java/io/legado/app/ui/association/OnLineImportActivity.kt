package io.legado.app.ui.association

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.feature.rss.source.RssSourceImportDialog
import io.legado.app.help.http.NetworkSafety
import io.legado.app.lib.dialogs.alert
import io.legado.app.ui.book.source.manage.BookSourceImportDialog
import io.legado.app.utils.showDialogFragment
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/**
 * 网络一键导入
 * 格式: legado://import/{path}?src={url}
 */
class OnLineImportActivity : BaseComposeActivity(transparent = true, imageBg = false) {

    private val viewModel by viewModels<OnLineImportViewModel>()
    private val rssImportSource = MutableStateFlow<String?>(null)
    private val bookImportSource = MutableStateFlow<String?>(null)

    @Composable
    override fun Content() {
        val rssSource by rssImportSource.collectAsStateWithLifecycle()
        rssSource?.let { RssSourceImportDialog(it, onClose = ::finish) }
        val bookSource by bookImportSource.collectAsStateWithLifecycle()
        bookSource?.let { BookSourceImportDialog(it, onClose = ::finish) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.successLive.observe(this) {
            when (it.first) {
                "bookSource" -> openComposeBookSourceImport(it.second)
                "rssSource" -> rssImportSource.value = it.second
                "replaceRule" -> showDialogFragment(
                    ImportReplaceRuleDialog(it.second, true)
                )
                "httpTts" -> showDialogFragment(
                    ImportHttpTtsDialog(it.second, true)
                )
                "theme" -> showDialogFragment(
                    ImportThemeDialog(it.second, true)
                )
                "txtRule" -> showDialogFragment(
                    ImportTxtTocRuleDialog(it.second, true)
                )
                "dictRule" -> showDialogFragment(
                    ImportDictRuleDialog(it.second, true)
                )
            }
        }
        viewModel.errorLive.observe(this) {
            finallyDialog(getString(R.string.error), it)
        }
        intent.data?.let {
            val url = it.getQueryParameter("src")
            if (url.isNullOrEmpty()) {
                finish()
                return
            }
            // 气泡包单独前置：兼容 ARC 的 `legado://import/bubblePackage` 与遗留 `legado:///bubble`，
            // 两者 path 大小写不固定，直接进气泡包导入，不能落到 determineType 的 readConfig 分支
            if (isBubbleImportPath(it.path)) {
                importBubblePack(url)
                return
            }
            when (it.path) {
                "/bookSource" -> openComposeBookSourceImport(url)

                "/rssSource" -> rssImportSource.value = url

                "/replaceRule" -> showDialogFragment(
                    ImportReplaceRuleDialog(url, true)
                )
                "/textTocRule" -> showDialogFragment(
                    ImportTxtTocRuleDialog(url, true)
                )
                "/httpTTS" -> showDialogFragment(
                    ImportHttpTtsDialog(url, true)
                )
                "/dictRule" -> showDialogFragment(
                    ImportDictRuleDialog(url, true)
                )
                "/theme" -> showDialogFragment(
                    ImportThemeDialog(url, true)
                )

                "/readConfig" -> confirmExternalImport("导入排版配置", url) {
                    viewModel.getBytes(url) { bytes ->
                        viewModel.importReadConfig(bytes, this::finallyDialog)
                    }
                }
                "/addToBookshelf" -> showDialogFragment(
                    AddToBookshelfDialog(url, true)
                )
                "/importonline" -> when (it.host) {
                    "booksource" -> openComposeBookSourceImport(url)
                    "rsssource" -> rssImportSource.value = url
                    "replace" -> showDialogFragment(
                        ImportReplaceRuleDialog(url, true)
                    )
                    "bubble", "bubblepack" -> importBubblePack(url)
                    else -> {
                        confirmExternalImport("导入外部配置", url) {
                            viewModel.determineType(url, this::finallyDialog)
                        }
                    }
                }
                else -> confirmExternalImport("导入外部配置", url) {
                    viewModel.determineType(url, this::finallyDialog)
                }
            }
        }
    }

    /** ARC 的 `legado://import/bubblePackage` 与遗留 `legado:///bubble` 都导向气泡包导入。 */
    private fun isBubbleImportPath(path: String?): Boolean = when (path?.lowercase(Locale.ROOT)) {
        "/bubblepack", "/bubblepackage", "/bubble" -> true
        else -> false
    }

    private fun importBubblePack(url: String) {
        confirmExternalImport("导入段评气泡包", url) {
            viewModel.getBytes(url) { bytes ->
                viewModel.importBubblePack(bytes, this::finallyDialog)
            }
        }
    }

    private fun confirmExternalImport(title: String, url: String, onConfirm: () -> Unit) {
        val check = runCatching { NetworkSafety.requirePublicHttpUrl(url) }
        if (check.isFailure) {
            finallyDialog(
                getString(R.string.error),
                check.exceptionOrNull()?.localizedMessage ?: "不允许导入该地址"
            )
            return
        }
        var confirmed = false
        alert(title, "确认从以下地址下载并导入？\n$url") {
            okButton {
                confirmed = true
                onConfirm()
            }
            cancelButton()
            onDismiss {
                if (!confirmed) finish()
            }
        }
    }

    private fun finallyDialog(title: String, msg: String) {
        alert(title, msg) {
            okButton()
            onDismiss {
                finish()
            }
        }
    }

    private fun openComposeBookSourceImport(source: String) {
        bookImportSource.value = source
    }

}
