package com.cloisgaeilge.radio.data

/**
 * Zero-cost local matcher for common multi-word Irish idioms and broadcast expressions.
 * Produces notes in the same "irish phrase = short meaning" format as server notes so
 * tapping a chip opens the Word Inspector identically.
 */
object IrishIdiomMatcher {

    private data class PhraseRule(
        val phraseLower: String,
        val regex: Regex,
        val tip: String,
    )

    private fun rule(phrase: String, meaning: String): PhraseRule {
        val escaped = Regex.escape(phrase)
            .replace("\\ ", "\\s+")
        val regex = Regex("(?<![\\p{L}\\p{N}])$escaped(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        return PhraseRule(
            phraseLower = phrase.lowercase(),
            regex = regex,
            tip = "$phrase = $meaning",
        )
    }

    // Ordered so longer, more specific expressions match before shorter sub-phrases.
    private val RULES: List<PhraseRule> = listOf(
        rule("i láthair na huaire", "at the present time"),
        rule("ar an gcéad dul síos", "first of all"),
        rule("a bheag nó a mhór", "more or less"),
        rule("go raibh maith agaibh", "thank you (plural)"),
        rule("go raibh maith agat", "thank you"),
        rule("ar deireadh thiar", "ultimately / in the end"),
        rule("ag an am céanna", "at the same time"),
        rule("de réir a chéile", "gradually / little by little"),
        rule("ar chor ar bith", "at all"),
        rule("beidh muid ar ais", "we'll be back"),
        rule("níl aon dabht", "there is no doubt"),
        rule("mar gheall ar", "because of / about"),
        rule("ó am go ham", "from time to time"),
        rule("as seo amach", "from now on"),
        rule("tá súil againn", "we hope"),
        rule("tá súil agam", "I hope"),
        rule("thar a bheith", "extremely / very"),
        rule("mar sin féin", "even so / nevertheless"),
        rule("mar sin de", "therefore / so"),
        rule("dá bharr sin", "because of that / consequently"),
        rule("dá bhrí sin", "therefore / consequently"),
        rule("ar aon nós", "anyway / in any case"),
        rule("ar a laghad", "at least"),
        rule("ar a mhéad", "at most"),
        rule("ar an aer", "on air"),
        rule("go dtí seo", "so far / up to now"),
        rule("cur i gcás", "for example / suppose"),
        rule("slán go fóill", "goodbye for now"),
        rule("fáilte romhaibh", "welcome (plural)"),
        rule("fáilte romhat", "welcome"),
        rule("buíochas le", "thanks to"),
        rule("mar gheall", "because / about"),
        rule("chomh maith", "as well / also"),
        rule("os cionn", "over / above / more than"),
        rule("os comhair", "in front of / before"),
        rule("faoi láthair", "at the moment / currently"),
        rule("faoi deara", "notice / cause"),
        rule("in aghaidh", "against / per"),
        rule("ar feadh", "throughout / for (duration)"),
        rule("i bhfeidhm", "in effect / in force"),
        rule("ar fáil", "available"),
        rule("le fios", "known"),
        rule("i gcónaí", "always"),
        rule("go dtí", "until / up to"),
        rule("go leor", "plenty / many"),
        rule("tar éis", "after"),
        rule("de réir", "according to"),
        rule("sa bhaile", "at home"),
        rule("le chéile", "together"),
        rule("ar fad", "altogether / completely"),
        rule("de bharr", "because of / due to"),
        rule("i gceist", "involved / in question"),
        rule("ó shin", "ago / since then"),
        rule("go mór", "greatly / very much"),
        rule("go maith", "well / good"),
        rule("ar aghaidh", "ahead / forward"),
        rule("i dtaobh", "regarding / about"),
        rule("ar nós", "like / such as"),
        rule("go háirithe", "especially / in particular"),
        rule("go mórmhór", "especially / mainly"),
        rule("go speisialta", "especially / specifically"),
        rule("i gcomparáid", "in comparison"),
        rule("i gcoitinne", "in general"),
        rule("ar ball", "soon / shortly"),
        rule("dar ndóigh", "of course"),
        rule("ar ndóigh", "of course"),
        rule("ní hamháin", "not only"),
        rule("ach oiread", "either (after negative)"),
        rule("go díreach", "exactly / directly"),
        rule("go tobann", "suddenly"),
        rule("go luath", "soon / early"),
        rule("go fóill", "yet / still"),
        rule("go minic", "often"),
        rule("go hannamh", "rarely"),
        rule("go hiomlán", "completely / entirely"),
        rule("ar deireadh", "finally / at last"),
        rule("i rith", "during"),
        rule("i measc", "among / amongst"),
        rule("i lár", "in the middle of"),
        rule("i ndiaidh", "after / following"),
        rule("in ann", "able to"),
        rule("ar tí", "about to"),
        rule("ar bith", "at all / any"),
        rule("ar ais", "back"),
        rule("amach anseo", "in the future"),
        rule("ó thuaidh", "northward / up north"),
        rule("ó dheas", "southward / down south"),
        rule("ar intinn", "in mind / intending"),
        rule("mar shampla", "for example"),
        rule("chun cinn", "forward / ahead"),
        rule("ar leith", "particular / special"),
        rule("gan dabht", "without doubt / undoubtedly"),
        rule("gan amhras", "without doubt"),
        rule("maidin mhaith", "good morning"),
        rule("tráthnóna maith", "good afternoon / evening"),
        rule("oíche mhaith", "good night"),
    )

    fun extract(gaText: String, maxNotes: Int = 2): List<String> {
        val text = gaText.trim()
        if (text.isEmpty() || maxNotes <= 0) return emptyList()

        val matchedPhrases = ArrayList<String>(maxNotes)
        val notes = ArrayList<String>(maxNotes)
        for (rule in RULES) {
            // Skip shorter sub-phrases already covered by a longer match (e.g. "mar gheall" after "mar gheall ar").
            if (matchedPhrases.any { existing -> existing.contains(rule.phraseLower) }) continue
            if (rule.regex.containsMatchIn(text)) {
                matchedPhrases.add(rule.phraseLower)
                notes.add(rule.tip)
                if (notes.size >= maxNotes) break
            }
        }
        return notes
    }
}
