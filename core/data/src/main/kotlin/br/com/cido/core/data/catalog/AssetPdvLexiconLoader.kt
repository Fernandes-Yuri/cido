package br.com.cido.core.data.catalog

import android.content.Context
import br.com.cido.core.domain.price.PdvLexicon

/**
 * Lazy loader for `core/data/src/main/assets/pdv_lexicon_ptbr.json`.
 */
object AssetPdvLexiconLoader {
    const val DEFAULT_ASSET_NAME = "pdv_lexicon_ptbr.json"

    fun loadFromContextAssets(
        context: Context,
        assetName: String = DEFAULT_ASSET_NAME,
    ): PdvLexicon {
        val appContext = context.applicationContext
        return runCatching {
            appContext.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { reader ->
                PdvLexicon.fromJson(reader.readText())
            }
        }.getOrDefault(PdvLexicon.EMPTY)
    }
}
