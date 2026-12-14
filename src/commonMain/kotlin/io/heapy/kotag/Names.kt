package io.heapy.kotag

// Keep just the fixed vocabulary. An input containing many different custom names
// cannot grow the table or leave user data in a process-wide string pool.
private const val MASK = 511
private fun slot(hash: Int): Int = (hash xor (hash ushr 16)) and MASK

private val names = arrayOfNulls<String>(MASK + 1).apply {
    val common = "a abbr address area article aside audio b base bdi bdo blockquote body br button canvas caption " +
        "cite code col colgroup data datalist dd del details dfn dialog div dl dt em embed fieldset figcaption " +
        "figure footer form h1 h2 h3 h4 h5 h6 head header hgroup hr html i iframe img input ins kbd label legend " +
        "li link main map mark math menu meta meter nav noscript object ol optgroup option output p picture pre " +
        "progress q rp rt ruby s samp script search section select selectedcontent slot small source span strong " +
        "style sub summary sup svg table tbody td template textarea tfoot th thead time title tr track u ul var " +
        "video wbr xmp g path circle rect defs use symbol desc " +
        "accept action alt aria-hidden aria-label aria-labelledby aria-describedby async autocomplete autofocus " +
        "charset checked class cols colspan content crossorigin d datetime decoding defer disabled download " +
        "enctype fill for height hidden href hreflang http-equiv id lang loading max media method min multiple " +
        "name onclick placeholder readonly rel required role rows rowspan scope selected size src srcset stroke " +
        "tabindex target type value viewbox width xmlns"
    for (name in common.split(' ')) {
        var index = slot(name.hashCode())
        while (this[index] != null) index = (index + 1) and MASK
        this[index] = name
    }
}

internal fun CharSequence.knownHtmlName(start: Int, end: Int, hash: Int): String? {
    val length = end - start
    var i = slot(hash)
    while (true) {
        val candidate = names[i] ?: return null
        if (candidate.length == length &&
            (regionMatches(start, candidate, 0, length) || matchesAscii(candidate, start))
        ) return candidate
        i = (i + 1) and MASK
    }
}
