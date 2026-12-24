package com.vgallery.app.ui.browser

/**
 * The part of the Adblock Plus / uBlock Origin filter syntax this browser understands: network
 * rules with the common options, exceptions, and plain CSS hiding rules. Anything else in a list
 * (scriptlets, redirects, procedural selectors) is skipped. Immutable once built.
 */
class FilterEngine private constructor(
    private val block: RuleIndex,
    private val allow: RuleIndex,
    private val genericCss: Set<String>,
    private val siteCss: Map<String, List<String>>,
    private val cssExceptions: Map<String, Set<String>>,
    private val noGenericCss: Set<String>,
) {
    val ruleCount: Int get() = block.size

    fun blocks(url: String, pageHost: String?, type: String): Boolean {
        val lower = url.lowercase()
        val host = hostOfUrl(lower) ?: return false
        val page = pageHost?.lowercase().orEmpty()
        val third = page.isNotEmpty() && baseDomain(host) != baseDomain(page)
        return block.matches(lower, host, page, third, type) &&
            !allow.matches(lower, host, page, third, type)
    }

    /** The style sheet that hides ad boxes on [pageHost]. */
    fun css(pageHost: String): String {
        val domains = domainAndParents(pageHost.lowercase()).toList()
        val everywhere = cssExceptions[""].orEmpty()
        val here = domains.flatMap { cssExceptions[it].orEmpty() }.toSet()
        val site = domains.asSequence().flatMap { siteCss[it].orEmpty().asSequence() }
            .filter { it !in here && it !in everywhere }
        val generic = when {
            domains.any { it in noGenericCss } -> ""
            here.none { it in genericCss } -> genericSheet
            else -> sheet(genericCss.asSequence().filter { it !in here && it !in everywhere })
        }
        return generic + sheet(site)
    }

    /** The rules nearly every page gets: some thousands of lines, so written once. */
    private val genericSheet: String by lazy {
        sheet(genericCss.asSequence().filter { it !in cssExceptions[""].orEmpty() })
    }

    // One rule per selector: a selector the engine cannot parse then drops only itself.
    private fun sheet(selectors: Sequence<String>): String =
        StringBuilder().apply { selectors.forEach { append(it).append("{display:none!important}\n") } }.toString()

    private class Rule(
        val pattern: String,
        val types: Set<String>?,
        val notTypes: Set<String>,
        val thirdParty: Boolean?,
        val domains: List<String>,
        val notDomains: List<String>,
    ) {
        private val regex: Regex? by lazy { runCatching { Regex(toRegex(pattern)) }.getOrNull() }

        fun applies(page: String, third: Boolean, type: String): Boolean {
            if (types != null && type !in types) return false
            if (type in notTypes) return false
            if (thirdParty != null && thirdParty != third) return false
            if (domains.isEmpty() && notDomains.isEmpty()) return true
            val here = domainAndParents(page).toList()
            if (notDomains.any { it in here }) return false
            return domains.isEmpty() || domains.any { it in here }
        }

        fun matchesUrl(url: String): Boolean = regex?.containsMatchIn(url) == true
    }

    /** Rules by the domain they name, else by a word their pattern needs in the URL. */
    private class RuleIndex {
        private val byDomain = HashMap<String, MutableList<Rule>>()
        private val byToken = HashMap<String, MutableList<Rule>>()
        private val rest = ArrayList<Rule>()
        var size = 0
            private set

        fun add(rule: Rule) {
            size++
            val domain = DOMAIN_ONLY.matchEntire(rule.pattern)?.groupValues?.get(1)
            if (domain != null) {
                byDomain.getOrPut(domain) { ArrayList(1) }.add(rule)
                return
            }
            val token = tokensNeededBy(rule.pattern).minByOrNull { byToken[it]?.size ?: 0 }
            if (token == null) rest.add(rule) else byToken.getOrPut(token) { ArrayList(1) }.add(rule)
        }

        fun matches(url: String, host: String, page: String, third: Boolean, type: String): Boolean {
            for (domain in domainAndParents(host)) {
                if (byDomain[domain]?.any { it.applies(page, third, type) } == true) return true
            }
            fun List<Rule>.hit() = any { it.applies(page, third, type) && it.matchesUrl(url) }
            // The same words WORD finds, read by hand: this runs for every request of a page.
            var start = 0
            for (i in 0..url.length) {
                if (i < url.length && url[i].let { it in 'a'..'z' || it in '0'..'9' || it == '%' }) continue
                if (i - start >= 3 && byToken[url.substring(start, i)]?.hit() == true) return true
                start = i + 1
            }
            return rest.hit()
        }
    }

    class Builder {
        private val block = RuleIndex()
        private val allow = RuleIndex()
        private val genericCss = LinkedHashSet<String>()
        private val siteCss = HashMap<String, MutableList<String>>()
        private val cssExceptions = HashMap<String, MutableSet<String>>()
        private val noGenericCss = HashSet<String>()

        fun add(raw: String): Builder {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return this
            val cosmetic = COSMETIC.find(line)
            if (cosmetic != null) addCss(line, cosmetic) else addNetwork(line)
            return this
        }

        fun build() = FilterEngine(block, allow, genericCss, siteCss, cssExceptions, noGenericCss)

        private fun addCss(line: String, marker: MatchResult) {
            val kind = marker.value
            if (kind != "##" && kind != "#@#") return
            val selector = line.substring(marker.range.last + 1)
            if (selector.startsWith("+js") || selector.startsWith("^") ||
                selector.any { it == '{' || it == '}' } || PROCEDURAL.containsMatchIn(selector)
            ) {
                return
            }
            val domains = line.substring(0, marker.range.first).lowercase()
                .split(',').filter { it.isNotBlank() }
            val named = domains.filter { !it.startsWith("~") && !it.endsWith(".*") }
            val excluded = domains.filter { it.startsWith("~") }.map { it.drop(1) }
            if (kind == "#@#") {
                if (domains.isEmpty()) cssExceptions.getOrPut("") { HashSet() }.add(selector)
                named.forEach { cssExceptions.getOrPut(it) { HashSet() }.add(selector) }
                return
            }
            excluded.forEach { cssExceptions.getOrPut(it) { HashSet() }.add(selector) }
            when {
                named.isNotEmpty() -> named.forEach { siteCss.getOrPut(it) { ArrayList(1) }.add(selector) }
                domains.size == excluded.size -> genericCss.add(selector)
            }
        }

        private fun addNetwork(line: String) {
            val exception = line.startsWith("@@")
            var pattern = line.removePrefix("@@")
            // A regular-expression rule: rare, and costly to test on every request.
            if (pattern.length > 1 && pattern.startsWith("/") && pattern.endsWith("/")) return
            var options = ""
            val dollar = pattern.lastIndexOf('$')
            if (dollar >= 0) {
                options = pattern.substring(dollar + 1)
                pattern = pattern.substring(0, dollar)
            }
            val types = HashSet<String>()
            val notTypes = HashSet<String>()
            var thirdParty: Boolean? = null
            var domains = emptyList<String>()
            var notDomains = emptyList<String>()
            for (option in options.lowercase().split(',').filter { it.isNotBlank() }) {
                val negated = option.startsWith("~")
                val name = option.removePrefix("~")
                when {
                    name == "third-party" || name == "3p" -> thirdParty = !negated
                    name == "first-party" || name == "1p" -> thirdParty = negated
                    name.startsWith("domain=") || name.startsWith("from=") -> {
                        val list = name.substringAfter('=').split('|')
                        domains = list.filter { !it.startsWith("~") }
                        notDomains = list.filter { it.startsWith("~") }.map { it.drop(1) }
                    }
                    name in TYPES -> (if (negated) notTypes else types).add(TYPES.getValue(name))
                    name == "important" || name == "all" || name == "match-case" -> Unit
                    exception && (name == "generichide" || name == "ghide" || name == "elemhide") -> {
                        DOMAIN_ONLY.matchEntire(pattern.lowercase())?.let { noGenericCss.add(it.groupValues[1]) }
                        return
                    }
                    else -> return
                }
            }
            pattern = pattern.lowercase()
            if (pattern.trim('*', '|', '^').length < 3 && domains.isEmpty()) return
            val rule = Rule(
                pattern, types.ifEmpty { null }, notTypes, thirdParty, domains, notDomains,
            )
            if (exception) allow.add(rule) else block.add(rule)
        }
    }

    companion object {
        private val COSMETIC = Regex("#@?[?$%]?#")
        private val PROCEDURAL = Regex(
            ":(-abp-|has-text|contains|matches-|xpath|style|remove|upward|min-text-length|watch-attr|others)",
        )
        private val DOMAIN_ONLY = Regex("""\|\|([a-z0-9.-]+)\^""")
        private val WORD = Regex("[a-z0-9%]{3,}")
        private val COMMON_WORDS = setOf("http", "https", "www", "com", "net", "org")
        private val TYPES = mapOf(
            "script" to "script", "image" to "image", "stylesheet" to "stylesheet", "css" to "stylesheet",
            "subdocument" to "subdocument", "frame" to "subdocument", "xmlhttprequest" to "xhr", "xhr" to "xhr",
            "media" to "media", "font" to "font", "popup" to "popup", "ping" to "ping", "websocket" to "websocket",
            "object" to "object", "other" to "other",
        )

        /** Words of [pattern] that every matching URL must contain whole. */
        private fun tokensNeededBy(pattern: String): List<String> = WORD.findAll(pattern)
            .filter { word ->
                val before = pattern.getOrNull(word.range.first - 1)
                val after = pattern.getOrNull(word.range.last + 1)
                before != null && before != '*' && after != null && after != '*'
            }
            .map { it.value }
            .filter { it !in COMMON_WORDS }
            .toList()

        private fun toRegex(pattern: String): String {
            var body = pattern
            val out = StringBuilder()
            if (body.startsWith("||")) {
                out.append("""^[a-z][a-z0-9+.-]*://(?:[^/?#]*\.)?""")
                body = body.drop(2)
            } else if (body.startsWith("|")) {
                out.append('^')
                body = body.drop(1)
            }
            val anchoredEnd = body.endsWith("|")
            if (anchoredEnd) body = body.dropLast(1)
            for (char in body) {
                when {
                    char == '*' -> out.append(".*")
                    char == '^' -> out.append("""(?:[^a-z0-9_.%-]|$)""")
                    char.isLetterOrDigit() -> out.append(char)
                    else -> out.append('\\').append(char)
                }
            }
            if (anchoredEnd) out.append('$')
            return out.toString()
        }

        private fun hostOfUrl(url: String): String? {
            val start = url.indexOf("://")
            if (start < 0) return null
            val authority = url.substring(start + 3).takeWhile { it != '/' && it != '?' && it != '#' }
            return authority.substringAfterLast('@').substringBefore(':').ifEmpty { null }
        }

        /** `a.b.example.com`, then `b.example.com`, `example.com`, `com`. */
        private fun domainAndParents(host: String): Sequence<String> =
            generateSequence(host.ifEmpty { null }) { it.substringAfter('.', "").ifEmpty { null } }

        /** The registrable part, close enough: `shop.example.com.bd` is `example.com.bd`. */
        private fun baseDomain(host: String): String {
            val labels = host.split('.')
            val twoPart = labels.size > 2 && labels.last().length == 2 &&
                labels[labels.size - 2] in setOf("co", "com", "net", "org", "gov", "edu", "ac")
            return labels.takeLast(if (twoPart) 3 else 2).joinToString(".")
        }
    }
}
