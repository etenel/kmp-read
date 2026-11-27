package com.compose.read.source

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * 阅读 3.0 的静态 HTML/CSS 和 JSON 规则。按响应内容选择解析器，保留字段和节点的上下文。
 */
class LegadoRuleEngine {
    fun elements(html: String, rule: String, baseUrl: String = ""): List<String> =
        elements(input(html, baseUrl), rule).map { it.html }

    fun texts(html: String, rule: String, baseUrl: String = ""): List<String> =
        texts(input(html, baseUrl), rule)

    fun text(html: String, rule: String, baseUrl: String = ""): String = text(input(html, baseUrl), rule)

    /** 按 DOM 提取正文，保留段落和换行；不会把实体中的尖括号再解释为 HTML。 */
    fun content(html: String, rule: String, baseUrl: String = ""): String = content(input(html, baseUrl), rule)

    internal fun input(html: String, baseUrl: String): RuleInput = RuleInput(baseUrl) { html }

    internal fun elements(input: RuleInput, rule: String): List<RuleInput> {
        if (input.session != null && SourceRuleSession.needsEvaluation(rule)) return input.session.elements(input, rule)
        if (rule.isBlank()) return emptyList()
        val replacement = input.rules.replacement(rule)
        if (replacement.selector.isBlank()) return emptyList()
        jsonRoot(input, replacement.selector)?.let { root ->
            return jsonValues(input.rules, root, replacement.selector) { value ->
                if (value == JsonNull) emptyList() else listOf(value)
            }.mapNotNull { value ->
                if (replacement.hasPattern) {
                    replacement.apply(value.sourceJsonText()).takeIf(String::isNotBlank)?.let(input::withText)
                } else RuleInput(input.baseUrl, jsonValue = value, rules = input.rules, session = input.session, readHtml = value::sourceJsonText)
            }
        }
        val nodes = evaluateRule(input, replacement.selector.trim(), allowExtraction = false) { matches, _ -> matches }
        return nodes.mapNotNull { node ->
            if (replacement.hasPattern) {
                replacement.apply(node.outerHtml()).takeIf(String::isNotBlank)?.let(input::withText)
            } else RuleInput(input.baseUrl, root = node, rules = input.rules, session = input.session, readHtml = node::outerHtml)
        }
    }

    internal fun texts(input: RuleInput, rule: String, forUrl: Boolean = false): List<String> {
        if (input.session != null && SourceRuleSession.needsEvaluation(rule)) {
            val value = input.session.evaluate(input, rule, forUrl = forUrl, stringList = true)
            return (if (value is kotlinx.serialization.json.JsonArray) value.map { it.sourceString() } else listOf(value.sourceString())).filter(String::isNotBlank)
        }
        literalField(input, rule, forUrl)?.let { return listOf(it).filter(String::isNotBlank) }
        val replacement = input.rules.replacement(rule)
        if (replacement.usesRawInput) return replacement.apply(input.html).lines().filter(String::isNotBlank)
        return values(input, replacement.selector, Output.TEXT, forUrl).map(replacement::apply).filter(String::isNotBlank)
    }

    internal fun text(input: RuleInput, rule: String, forUrl: Boolean = false): String {
        if (input.session != null && SourceRuleSession.needsEvaluation(rule)) return input.session.text(input, rule, forUrl)
        literalField(input, rule, forUrl)?.let { return it }
        val replacement = input.rules.replacement(rule)
        if (replacement.usesRawInput) return replacement.apply(input.html)
        val matches = values(input, replacement.selector, Output.TEXT, forUrl)
        // Legado getString(isUrl=true) uses one matching link; getStringList keeps all matches.
        return replacement.apply(if (forUrl) matches.firstOrNull().orEmpty() else matches.joinToString("\n"))
    }

    private fun literalField(input: RuleInput, rule: String, forUrl: Boolean): String? {
        val trimmed = rule.trim()
        if (trimmed.startsWith("@js:", true)) return ruleStringLiteral(trimmed.drop(4).trim())
        if (trimmed.startsWith("<js>", true) && trimmed.endsWith("</js>", true)) {
            return ruleStringLiteral(trimmed.drop(4).dropLast(5).trim())
        }
        if ("{{" !in rule || "##" in rule) return null
        val matches = htmlFieldTemplate.findAll(rule).toList()
        if (matches.isEmpty() || "{{" in htmlFieldTemplate.replace(rule, "")) return null
        val parts = matches.map { match ->
            val expression = match.groupValues[1].trim()
            val literal = ruleStringLiteral(expression)
            when {
                literal != null -> literal
                expression.startsWith("@@") -> values(input, expression.drop(2), Output.TEXT, forUrl).joinToString("\n")
                else -> return null
            }
        }.iterator()
        return htmlFieldTemplate.replace(rule) { parts.next() }
    }

    internal fun content(input: RuleInput, rule: String): String {
        if (input.session != null && SourceRuleSession.needsEvaluation(rule)) {
            val value = input.session.evaluate(input, rule, content = true).sourceString()
            return if (SourceRuleSession.endsWithScript(rule) && htmlInJson.containsMatchIn(value)) paragraphText(Ksoup.parseBodyFragment(value, input.baseUrl).body()) else value.trim()
        }
        val replacement = input.rules.replacement(rule)
        if (replacement.usesRawInput) {
            return paragraphText(Ksoup.parseBodyFragment(replacement.apply(input.html), input.baseUrl).body())
        }
        return replacement.apply(values(input, replacement.selector, Output.CONTENT).joinToString("\n")).trim()
    }

    private fun values(input: RuleInput, selector: String, output: Output, forUrl: Boolean = false): List<String> {
        val rule = selector.trim()
        if (rule.isBlank()) return emptyList()
        jsonRoot(input, rule)?.let { data ->
            return jsonValues(input.rules, data, rule, forUrl) { value ->
                if (output == Output.CONTENT && value !is JsonPrimitive) return@jsonValues emptyList()
                val raw = value.sourceJsonText()
                val text = if (output == Output.CONTENT && htmlInJson.containsMatchIn(raw)) {
                    paragraphText(Ksoup.parseBodyFragment(raw, input.baseUrl).body())
                } else raw
                text.takeIf(String::isNotBlank)?.let(::listOf).orEmpty()
            }
        }
        val root = input.root
        // The common chapter fields are simply "text" and "href". Read them
        // from the matched node without serializing and reparsing the fragment.
        if (root != null && !rule.startsWith("abs:") && (rule in extractionNames || isAttribute(rule))) {
            return extract(listOf(root), rule, output)
        }
        return evaluateRule(input, rule, allowExtraction = true) { matches, extraction ->
            extract(matches, extraction ?: "text", output)
        }
    }

    private fun jsonRoot(input: RuleInput, rule: String): JsonElement? {
        val selector = rule.trim()
        if (selector.startsWith("@css:", true) || selector.startsWith("@@") || selector.startsWith("@xpath:", true)) return null
        val data = input.json
        if (data == null && (isExplicitJsonPath(selector) || jsonPlaceholder.containsMatchIn(selector))) {
            throw IllegalArgumentException("JSONPath 规则需要有效的 JSON 响应")
        }
        return data
    }

    private fun <T> jsonValues(
        rules: PageRules,
        root: JsonElement,
        rule: String,
        forUrl: Boolean = false,
        read: (JsonElement) -> List<T>,
    ): List<T> {
        val plan = rules.json(rule)
        plan.branches?.let { branches ->
            return combine(branches) { branch -> jsonValues(rules, root, branch, forUrl, read) }
        }
        val normalized = plan.path
        if (plan.placeholders.isNotEmpty()) {
            fun path(match: MatchResult) = match.groupValues[1].ifEmpty { match.groupValues[2] }.trim()
            plan.placeholders.singleOrNull()?.takeIf { it.value == normalized }?.let { match ->
                return flattenJsonSelection(rules.query(root, path(match))).flatMap(read)
            }
            val text = StringBuilder()
            var cursor = 0
            for (match in plan.placeholders) {
                val value = rules.query(root, path(match)).firstOrNull { it is JsonPrimitive && it != JsonNull }
                    ?.sourceJsonText()?.takeIf(String::isNotBlank) ?: return emptyList()
                text.append(normalized.substring(cursor, match.range.first))
                text.append(if (forUrl) encodeSourceValue(value, SourceEncoding.UTF8) else value)
                cursor = match.range.last + 1
            }
            text.append(normalized.substring(cursor))
            return read(JsonPrimitive(text.toString()))
        }
        return flattenJsonSelection(rules.query(root, normalized)).flatMap(read)
    }

    private fun <T> combine(branches: RuleBranches, evaluate: (String) -> List<T>): List<T> {
        val groups = mutableListOf<List<T>>()
        for (branch in branches.rules) {
            val values = evaluate(branch)
            if (values.isNotEmpty()) {
                if (branches.operator == "||") return values
                groups.add(values)
            }
        }
        return if (branches.operator == "%%") {
            // 阅读按第一个非空分组的长度交错合并。
            groups.firstOrNull()?.indices?.flatMap { index -> groups.mapNotNull { it.getOrNull(index) } }
                ?: emptyList()
        } else groups.flatten()
    }

    private fun <T> evaluateRule(
        input: RuleInput, rule: String, allowExtraction: Boolean,
        read: (List<Element>, String?) -> List<T>,
    ): List<T> {
        val plan = input.rules.html(rule, allowExtraction)
        plan.branches?.let { branches ->
            return combine(branches) { branch ->
                evaluateRule(input, (if (plan.css) "@css:" else "") + branch, allowExtraction, read)
            }
        }
        if (plan.selectors.isEmpty() && plan.extraction == null) return emptyList()
        val row = input.root?.takeUnless { plan.needsFragmentDocument }
        if (plan.selectors.isEmpty() && row != null) return read(listOf(row), plan.extraction)
        val root = row ?: input.parsed.document
        var nodes: List<Element> = listOf(root)
        if (plan.css && plan.selectors.isNotEmpty()) {
            nodes = root.select(plan.selectors.single().selector).toList()
        } else {
            for (selector in plan.selectors) nodes = nodes.flatMap { select(it, selector) }
        }
        if (plan.selectors.isEmpty()) {
            val body = input.parsed.document.body()
            val children = body.children().toList()
            val singleRoot = children.singleOrNull()?.takeIf { body.textNodes().all { it.isBlank() } }
            nodes = input.parsed.fragmentRoots ?: if (plan.extraction in extractionNames) listOf(singleRoot ?: body)
            else children.ifEmpty { listOf(body) }
        }
        return read(nodes, plan.extraction)
    }

    internal class PageRules {
        private val replacements = mutableMapOf<String, Replacement>()
        private val htmlPlans = mutableMapOf<Pair<String, Boolean>, HtmlPlan>()
        private val jsonPlans = mutableMapOf<String, JsonPlan>()
        private val jsonPaths = mutableMapOf<String, (JsonElement) -> List<JsonElement>>()

        fun replacement(rule: String): Replacement = replacements.getOrPut(rule) {
            rejectSourceScript(rule)
            Replacement.parse(rule)
        }

        fun html(rule: String, allowExtraction: Boolean): HtmlPlan = htmlPlans.getOrPut(rule to allowExtraction) {
            checkSupported(rule)
            val css = rule.startsWith("@css:", ignoreCase = true)
            val normalized = when {
                css -> rule.substring(5).trim()
                rule.startsWith("@@") -> rule.substring(2).trim()
                else -> rule
            }
            val branches = branches(normalized)
            if (branches != null) return@getOrPut HtmlPlan(css, branches)
            val parts = splitOutside(normalized.trimStart('@', ' '), "@").filter(String::isNotBlank)
            val extraction = parts.lastOrNull()?.takeIf {
                allowExtraction && (parts.size > 1 || it in extractionNames || isAttribute(it))
            }
            val selectors = if (extraction == null) parts else parts.dropLast(1)
            require(!css || selectors.size <= 1) { "CSS 规则只能使用末尾的 @属性，请用 CSS 空格或 > 连接选择器" }
            val parsed = selectors.map { if (css) IndexedSelector(it, null, false, false) else IndexedSelector.parse(it) }
            // Keep fragment semantics for selectors that inspect siblings, positions or the synthetic document.
            val needsFragment = parsed.any { selector ->
                val value = selector.selector
                (css || !legacySelector(value)) &&
                    (fragmentContext.containsMatchIn(value) || value.count { it == '>' } > 1)
            }
            HtmlPlan(css, null, parsed, extraction, needsFragment)
        }

        fun json(rule: String): JsonPlan = jsonPlans.getOrPut(rule) {
            val path = rule.trim().let { if (it.startsWith("@json:", true)) it.drop(6).trim() else it }
            val placeholders = jsonPlaceholder.findAll(path).toList()
            checkSupported(if (placeholders.isEmpty()) path else jsonPlaceholder.replace(path, ""), allowJson = true)
            require(path.isNotBlank()) { "请在 @json: 后填写 JSONPath" }
            JsonPlan(path, placeholders, branches(path))
        }

        fun query(root: JsonElement, path: String): List<JsonElement> =
            jsonPaths.getOrPut(path) { SourceJsonPath.compile(path) }(root)
    }

    internal data class HtmlPlan(
        val css: Boolean,
        val branches: RuleBranches?,
        val selectors: List<IndexedSelector> = emptyList(),
        val extraction: String? = null,
        val needsFragmentDocument: Boolean = false,
    )

    internal data class JsonPlan(val path: String, val placeholders: List<MatchResult>, val branches: RuleBranches?)
    internal data class RuleBranches(val operator: String, val rules: List<String>)

    private fun extract(nodes: List<Element>, terminal: String, output: Output): List<String> {
        if (terminal == "html" || terminal == "all") {
            if (output == Output.CONTENT) return nodes.map(::paragraphText).filter(String::isNotBlank)
            return listOf(nodes.joinToString("\n") { node ->
                if (terminal == "html" && node.select("script, style").isNotEmpty()) {
                    node.clone().apply { select("script, style").remove() }.outerHtml()
                } else node.outerHtml()
            }).filter(String::isNotBlank)
        }
        val values = nodes.map { element ->
            when (terminal) {
                "text" -> if (output == Output.CONTENT) paragraphText(element) else element.text()
                "ownText" -> element.ownText()
                "textNodes" -> element.textNodes().map { it.text().trim() }
                    .filter(String::isNotEmpty).joinToString("\n")
                else -> element.attr(terminal)
            }
        }.filter(String::isNotBlank)
        return if (terminal in extractionNames) values else values.distinct()
    }

    private fun select(root: Element, indexed: IndexedSelector): List<Element> {
        val selector = indexed.selector
        val elements = when {
            selector.isEmpty() || selector == "children" -> root.children().toList()
            selector.startsWith("class.") -> {
                val classes = selector.substring(6).trim().split(classWhitespace)
                root.getElementsByClass(classes.first()).filter { node -> classes.drop(1).all(node::hasClass) }
            }
            selector.startsWith("tag.") -> root.getElementsByTag(selector.substring(4)).toList()
            selector.startsWith("id.") -> root.getAllElements().filter { it.id() == selector.substring(3) }
            selector.startsWith("text.") -> root.getAllElements()
                .filter { it.ownText().contains(selector.substring(5), ignoreCase = true) }
            else -> root.select(selector).toList()
        }
        return indexed.apply(elements)
    }

    private fun paragraphText(element: Element): String {
        val text = StringBuilder()
        fun newline() {
            if (text.isNotEmpty() && text.last() != '\n') text.append('\n')
        }
        fun visit(node: Node) {
            when (node) {
                is TextNode -> text.append(node.getWholeText().replace(inlineWhitespace, " "))
                is Element -> {
                    if (node.normalName() in ignoredContentTags) return
                    if (node.normalName() == "br") {
                        newline()
                        return
                    }
                    val block = node.isBlock()
                    if (block) newline()
                    node.childNodes().forEach(::visit)
                    if (block) newline()
                }
            }
        }
        visit(element)
        return text.toString().replace('\u00a0', ' ').lines().map(String::trim)
            .filter { it.isNotEmpty() }.joinToString("\n")
    }

    private val classWhitespace = Regex("\\s+")
    private val htmlFieldTemplate = Regex("""\{\{([^{}]*)\}\}""")

    private enum class Output { TEXT, CONTENT }

    internal data class Replacement(val selector: String, val pattern: String?, val value: String, val first: Boolean) {
        val hasPattern: Boolean get() = !pattern.isNullOrEmpty()
        val usesRawInput: Boolean get() = selector.isBlank() && hasPattern

        private val compiled: Regex? by lazy(LazyThreadSafetyMode.NONE) {
            pattern?.takeIf(String::isNotEmpty)?.let {
                try {
                    Regex(it)
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("无效的书源正则表达式：$it", error)
                }
            }
        }

        fun apply(text: String): String {
            val regex = compiled ?: return text
            return if (first) {
                regex.find(text)?.value?.let { regex.replaceFirst(it, value) }.orEmpty()
            } else regex.replace(text, value)
        }

        companion object {
            fun parse(rule: String): Replacement {
                val parts = rule.split("##")
                return Replacement(parts[0], parts.getOrNull(1), parts.getOrNull(2).orEmpty(), parts.size > 3)
            }
        }
    }

    internal data class IndexedSelector(val selector: String, val indices: String?, val exclude: Boolean, val ranges: Boolean) {
        fun apply(elements: List<Element>): List<Element> {
            if (indices == null || elements.isEmpty()) return elements
            val count = elements.size
            val selected = linkedSetOf<Int>()
            fun absolute(value: Int): Int = if (value < 0) count + value else value
            for (part in indices.split(if (ranges) ',' else ':')) {
                if (ranges && ':' in part) {
                    val range = part.split(':').map { it.trim() }
                    require(range.size in 2..3) { "无效的书源索引区间：$part" }
                    val start = absolute(range[0].toIntOrNull() ?: 0)
                    val end = absolute(range[1].toIntOrNull() ?: -1)
                    if ((start < 0 && end < 0) || (start >= count && end >= count)) continue
                    val from = start.coerceIn(0, count - 1)
                    val to = end.coerceIn(0, count - 1)
                    val stepValue = range.getOrNull(2)?.toIntOrNull() ?: 1
                    val step = if (stepValue > 0) stepValue else (count + stepValue).coerceAtLeast(1)
                    selected.addAll(if (from <= to) from..to step step else from downTo to step step)
                } else {
                    val index = absolute(part.trim().toInt())
                    if (index in elements.indices) selected.add(index)
                }
            }
            return if (exclude) elements.filterIndexed { index, _ -> index !in selected }
            else selected.map(elements::get)
        }

        companion object {
            private val bracketIndex = Regex("^(.*)\\[(!?)([-\\d,:\\s]+)\\]$")
            private val legacyIndex = Regex("^(.*?)([.!])(-?\\d+(?::-?\\d+)*)$")

            fun parse(rule: String): IndexedSelector {
                bracketIndex.matchEntire(rule)?.let {
                    return IndexedSelector(it.groupValues[1], it.groupValues[3], it.groupValues[2] == "!", true)
                }
                legacyIndex.matchEntire(rule)?.let {
                    return IndexedSelector(it.groupValues[1], it.groupValues[3], it.groupValues[2] == "!", false)
                }
                return IndexedSelector(rule, null, false, false)
            }
        }
    }

    companion object {
        private val attributes = setOf("href", "src", "title", "content", "value", "alt", "abs:href", "abs:src")
        private val jsonPlaceholder = Regex("""\{\{(\s*\$[^{}]+)\}\}|\{(\s*\$[^{}]+)\}""")
        private val htmlInJson = Regex("""</?(?:p|br|div|span|em|b|strong|i|a|article|section|blockquote|ul|ol|li|script|style)\b[^>]*>""",
            RegexOption.IGNORE_CASE)
        private val extractionNames = setOf("text", "ownText", "textNodes", "html", "all")
        private val ignoredContentTags = setOf("script", "style", "noscript", "iframe")

        private val inlineWhitespace = Regex("[\\t\\r\\n ]+")
        private val fragmentContext = Regex("[:+~]|(?:^|[^\\w.-])(?:body|head|html)(?=$|[^\\w-])", RegexOption.IGNORE_CASE)
        private val legacyPrefixes = listOf("class.", "tag.", "id.", "text.")
        private val branchOperators = listOf("||", "&&", "%%")

        private fun legacySelector(value: String): Boolean = value.isEmpty() || value == "children" ||
            legacyPrefixes.any(value::startsWith)

        private fun branches(rule: String): RuleBranches? {
            for (operator in branchOperators) {
                if (operator !in rule) continue
                val parts = splitOutside(rule, operator)
                if (parts.size > 1) return RuleBranches(operator, parts)
            }
            return null
        }

        private fun checkSupported(rule: String, allowJson: Boolean = false) {
            val lower = rule.trim().lowercase()
            val unsupported = when {
                lower.contains("@js:") || lower.contains("<js>") || lower.contains("{{") -> "JavaScript"
                lower.startsWith("@xpath:") || (!allowJson && lower.startsWith("/")) -> "XPath"
                !allowJson && isExplicitJsonPath(lower) -> "JSONPath"
                lower.contains("@get:") || lower.contains("@put:") -> "变量"
                else -> null
            }
            require(unsupported == null) { "暂不支持 $unsupported 书源规则，请使用静态 HTML/CSS 或 JSONPath 规则" }
        }

        private fun isExplicitJsonPath(rule: String): Boolean =
            rule.startsWith("@json:", true) || rule == "$" || rule.startsWith("$.") || rule.startsWith("$[")

        private fun isAttribute(rule: String): Boolean = rule.startsWith("data-") || rule.startsWith("aria-") || rule in attributes

        /** CSS 属性值、伪类参数和转义字符内的分隔符不参与规则拆分。 */
        private fun splitOutside(value: String, separator: String): List<String> {
            val result = mutableListOf<String>()
            var quote: Char? = null
            var bracketDepth = 0
            var parenthesisDepth = 0
            var braceDepth = 0
            var escaped = false
            var start = 0
            var index = 0
            while (index < value.length) {
                val char = value[index]
                if (escaped) {
                    escaped = false
                } else if (char == '\\') {
                    escaped = true
                } else if (quote != null) {
                    if (char == quote) quote = null
                } else when (char) {
                    '\'', '"' -> quote = char
                    '[' -> bracketDepth++
                    ']' -> bracketDepth--
                    '(' -> parenthesisDepth++
                    ')' -> parenthesisDepth--
                    '{' -> braceDepth++
                    '}' -> braceDepth--
                    else -> if (bracketDepth == 0 && parenthesisDepth == 0 && braceDepth == 0 && value.startsWith(separator, index)) {
                        result.add(value.substring(start, index).trim())
                        index += separator.length
                        start = index
                        continue
                    }
                }
                index++
            }
            result.add(value.substring(start).trim())
            return result
        }
    }
}


/** A page or matched fragment. It lives only for the current source operation. */
internal class RuleInput(
    val baseUrl: String, val root: Element? = null, jsonValue: JsonElement? = null,
    val rules: LegadoRuleEngine.PageRules = LegadoRuleEngine.PageRules(), val session: SourceRuleSession? = null, readHtml: () -> String,
) {
    fun withText(text: String): RuleInput = RuleInput(baseUrl, rules = rules, session = session) { text }
    fun withSession(session: SourceRuleSession?): RuleInput = RuleInput(baseUrl, root, json, rules, session) { html }

    val html: String by lazy(LazyThreadSafetyMode.NONE, readHtml)
    val json: JsonElement? by lazy(LazyThreadSafetyMode.NONE) {
        jsonValue ?: if (root == null) {
            val start = html.firstOrNull { it != '\uFEFF' && !it.isWhitespace() }
            if (start == '{' || start == '[') {
                try {
                    BookSourceParser.json.parseToJsonElement(html.trimStart().removePrefix("\uFEFF"))
                } catch (_: IllegalArgumentException) {
                    null
                }
            } else null
        } else null
    }
    val parsed: ParsedRuleInput by lazy(LazyThreadSafetyMode.NONE) {
        // HTML5 parsers drop standalone table cells/rows without this context.
        val tag = fragmentTag.find(html)?.groupValues?.get(1)?.lowercase()
        val wrapped = when (tag) {
            "tr" -> "<table><tbody>$html</tbody></table>"
            "td", "th" -> "<table><tbody><tr>$html</tr></tbody></table>"
            "tbody", "thead", "tfoot", "caption", "colgroup" -> "<table>$html</table>"
            else -> html
        }
        val document = Ksoup.parse(wrapped, baseUrl)
        document.outputSettings().prettyPrint(false)
        ParsedRuleInput(document, if (wrapped != html && tag != null) document.select(tag).toList() else null)
    }

    private companion object {
        val fragmentTag = Regex("^\\s*<([a-zA-Z]+)(?:\\s|>)")
    }
}

internal data class ParsedRuleInput(val document: Document, val fragmentRoots: List<Element>?)
