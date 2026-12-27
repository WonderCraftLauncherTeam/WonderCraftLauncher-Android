package com.WCLTeam.WonderCraftLauncher.util

import android.content.Context
import com.WCLTeam.WonderCraftLauncher.R
import java.io.IOException

/**
 * 壳侧法律文档：从 assets/legal/<语言目录>/ 读取用户协议与隐私政策。
 * 最小实现，不移植上游源码。
 */
object LegalAgreement {
    private const val ASSET_ROOT = "legal/"
    private const val FALLBACK_DIR = "en"

    enum class Document(val fileName: String, val titleRes: Int) {
        EULA("eula.txt", R.string.legal_eula),
        PRIVACY_POLICY("privacy.txt", R.string.legal_privacy),
    }

    fun load(context: Context, document: Document): String {
        val requested = runCatching { context.getString(R.string.legal_document_dir) }
            .getOrDefault(FALLBACK_DIR)
            .ifBlank { FALLBACK_DIR }
        return try {
            read(context, requested, document)
        } catch (first: IOException) {
            if (requested == FALLBACK_DIR) throw first
            read(context, FALLBACK_DIR, document)
        }
    }

    private fun read(context: Context, dir: String, document: Document): String {
        val path = "$ASSET_ROOT$dir/${document.fileName}"
        return context.assets.open(path).bufferedReader().use { it.readText() }
    }
}
