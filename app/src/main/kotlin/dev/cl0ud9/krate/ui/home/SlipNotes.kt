package dev.cl0ud9.krate.ui.home

import dev.cl0ud9.krate.ui.components.releaseNoteItems
import dev.cl0ud9.krate.ui.util.BOLD_TITLE_LINE
import dev.cl0ud9.krate.ui.util.HEADER_LINE
import dev.cl0ud9.krate.ui.util.QUOTE_LINE
import dev.cl0ud9.krate.ui.util.cleanReleaseNotes

// the catalog cuts notes off at this length, usually mid-line
private const val NOTES_LIMIT = 2000
private const val SHORTEST_LINE = 3

// a line this long still fits the delivery card uncut
private const val HEADLINE_FITS = 46
private const val HEADLINES = 2

// said for a release whose notes only list work on the code itself
internal const val UPKEEP_ONLY = "Mostly behind-the-scenes upkeep"

private val SKIPPED_HEADING =
    Regex("""(?i)contributor|checksum|sha-?256|sponsor|donat|support (the|us|me)\b|which (file|apk)|^downloads?$""")
private val DEPENDENCY_HEADING = Regex("""(?i)dependenc|\bdeps\b|librar(y|ies)""")

private val ANY_BULLET = Regex("""^(\s*)(?:[-*+•]|\d{1,2}[.)])\s+(.*)$""")

// asks for money, file listings and other things that are not a change to the app
private val JUNK =
    Regex(
        """(?i)patreon|open\s?collective|ko-?fi|buy me a coffee|paypal|liberapay|\bdonat(e|es|ing|ion|ions)\b|""" +
            """become a sponsor|github sponsors|sponsor (me|us|this|the)|support (the )?(development|developer)|""" +
            """support (me|us)\b|full ?changelog|past release notes|first contribution|\.apk\b|\b[0-9a-f]{40,}\b""",
    )

// someone talking about themselves or greeting the reader, only asked of loose paragraphs
private val PERSONAL = Regex("""\bI\b|\bI'm\b|\bI've\b|\b[Mm]y\b|^(?i)(we|hi|hey|hello|thanks|thank you|sorry)\b""")

private val CREDIT_IN_BRACKETS =
    Regex("""(?i)\s*\((?:(?:by|thanks(?: to)?)\s+)?@[\w.\-\[\]]+(?:\s*(?:,|&|and)\s*@[\w.\-\[\]]+)*!?\)""")
private val CREDIT =
    Regex(
        """(?i)(?:^|\s+)(?:by|thanks(?: to)?|-)\s+@[\w\-\[\]]+(?:\s*(?:,|&|and)\s*@[\w\-\[\]]+)*""" +
            """(?:\s+in\s+(?:\[[^\]]*]\([^)]*\)|#\d+|https?://\S+))?!?""",
    )
private val IMAGE = Regex("""!\[[^\]]*]\([^)]*\)""")
private val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
private val URL = Regex("""<?https?://[^\s)>]+>?""")
private val REFERENCE =
    Regex(
        """(?i)\s*\(\s*(?:(?:closes|close|fixes|fix|resolves|refs?)\s+)?(?:[\w.\-/]*#\d+|[0-9a-f]{7,40})""" +
            """(?:\s*,\s*(?:[\w.\-/]*#\d+|[0-9a-f]{7,40}))*\s*\)""",
    )
private val TRAILING_REFERENCE = Regex("""(?i),?\s*\b(?:closes|fixes|resolves|in)\s+(?:[\w.\-/]*#\d+[,\s]*)+$""")
private val STRONG_MARKS = Regex("""\*\*|__|~~|`""")
private val STAR_EMPHASIS = Regex("""(?<![\w*])\*(?!\s)([^*]+?)(?<!\s)\*(?![\w*])""")
private val LINE_EMPHASIS = Regex("""(?<!\w)_(?!\s)([^_]+?)(?<!\s)_(?!\w)""")
private val LEADING_SYMBOLS = Regex("""^[^\p{L}\p{N}"'(\[]+""")
private val EMPTY_BRACKETS = Regex("""\(\s*\)""")
private val PERSONAL_ASIDE = Regex("""\s*\([^()]*\b(?:I|I'm|I've|[Mm]y)\b[^()]*\)""")
private val UNCLOSED_BRACKET = Regex("""\s*\([^)]*$""")
private val DANGLING = Regex("""(?i)\s+(?:see|in|at|via)\s*:?$""")
private val SPACES = Regex("""\s+""")
private val FIRST_SENTENCE = Regex("""^(.{30,}?(?<!e\.g)(?<!i\.e)(?<!vs)[.!])\s+\p{Lu}.*$""")

private val KIND_PREFIX =
    Regex(
        """(?i)^(feat|feature|fix|bugfix|chore|refactor|perf|docs|style|tests?|build|ci|revert|deps)""" +
            """(?:\(([^)]*)\))?!?\s*:\s*""",
    )
private val UPKEEP_PREFIXES = setOf("chore", "refactor", "docs", "style", "test", "tests", "build", "ci")
private val DEPENDENCY_LINE =
    Regex(
        """(?i)^bumps?\b|^(update[ds]?|upgrade[ds]?)\b.*\b(dependenc(y|ies)|deps|librar(y|ies)|gradle|agp|""" +
            """kotlin|compose|sdk)\b|^dependency (updates?|bumps?)""",
    )
private val UPKEEP_LINE =
    Regex(
        """(?i)code clean-?ups?|compiler warnings|baseline profile|translations?\b|\brefactor|migrat\w* to\b|""" +
            """reuse compliant""",
    )

// a line naming two or more pieces of code is written for developers
private val CODE_TALK = Regex("""`[^`]+`.*`[^`]+`""")

// only a change is worth quoting; the rest is work on the code itself
private enum class Kind { CHANGE, UPKEEP, DEPENDENCY }

private data class Change(
    val text: String,
    val kind: Kind,
)

private class Section(
    val heading: String,
) {
    val lines = mutableListOf<String>()
}

// up to [max] short, human lines on what changed, from release notes as written for GitHub. Empty when the notes say
// nothing worth repeating
internal fun releaseNoteLines(
    notes: String?,
    max: Int,
): List<String> {
    if (notes.isNullOrBlank()) return emptyList()
    val whole = if (notes.length >= NOTES_LIMIT) notes.substringBeforeLast('\n') else notes
    val sections =
        sections(cleanReleaseNotes(whole).substringBefore("<!--").lines())
            .filterNot { SKIPPED_HEADING.containsMatchIn(it.heading) }
    // loose paragraphs only speak for a release that lists nothing
    val bulleted = sections.any { section -> section.lines.any { ANY_BULLET.matches(it) } }
    val changes =
        sections.flatMap { section ->
            val raw = if (bulleted) bulletItems(section.lines) else paragraphs(section.lines)
            raw.mapNotNull { readable(it, section.heading) }
        }
    return worthSaying(changes).take(max)
}

// the changes a person would notice, or the one line standing in for a release that is all work on the code
private fun worthSaying(changes: List<Change>): List<String> {
    val noticed = changes.filter { it.kind == Kind.CHANGE }.map { it.text }
    return when {
        noticed.isNotEmpty() -> noticed.distinct()
        changes.isEmpty() -> emptyList()
        else -> listOf(UPKEEP_ONLY)
    }
}

// the changes that can be read at a glance; when every one is long, the first alone, given room to wrap
internal fun headlines(lines: List<String>): List<String> =
    lines.filter { it.length <= HEADLINE_FITS }.take(HEADLINES).ifEmpty { lines.take(1) }

private fun sections(lines: List<String>): List<Section> {
    val sections = mutableListOf(Section(""))
    var fenced = false
    lines.forEach { line ->
        val heading = HEADER_LINE.matchEntire(line.trim()) ?: BOLD_TITLE_LINE.matchEntire(line)
        when {
            line.trimStart().startsWith("```") -> fenced = !fenced
            fenced -> Unit
            heading != null -> sections += Section(heading.groupValues.last().trim())
            else -> sections.last().lines += line
        }
    }
    return sections
}

// the top-level bullets with their wrapped lines; what's nested under one is detail, unless the one above is only a
// label such as "Reader:"
private fun bulletItems(lines: List<String>): List<String> {
    // the indent of the outermost bullets; a section with none has nothing to keep
    val top =
        lines
            .mapNotNull {
                ANY_BULLET
                    .matchEntire(it)
                    ?.groupValues
                    ?.get(1)
                    ?.length
            }.minOrNull() ?: 0
    val kept = mutableListOf<String>()
    var labelled = false
    var open = false
    lines.forEach { line ->
        val bullet = ANY_BULLET.matchEntire(line)
        if (bullet != null) {
            val nested = bullet.groupValues[1].length > top
            val text = bullet.groupValues[2].trim()
            if (!nested) labelled = text.trimEnd('*', '_').endsWith(":")
            open = if (nested) labelled else !labelled
            if (open) kept += "- $text"
        } else if (open && line.isNotBlank() && line.first().isWhitespace()) {
            kept += line.trim()
        } else {
            open = false
        }
    }
    return releaseNoteItems(kept.joinToString("\n"))
}

private fun paragraphs(lines: List<String>): List<String> =
    lines
        .map { it.trim() }
        .filter { it.isNotEmpty() && !QUOTE_LINE.matches(it) && !PERSONAL.containsMatchIn(it) }

private fun readable(
    raw: String,
    heading: String,
): Change? {
    if (JUNK.containsMatchIn(raw)) return null
    val bare = plainWords(raw)
    val prefix = KIND_PREFIX.find(bare)
    val type =
        prefix
            ?.groupValues
            ?.get(1)
            ?.lowercase()
    val scope =
        prefix
            ?.groupValues
            ?.get(2)
            ?.lowercase()
    val text = tidy(prefix?.let { bare.substring(it.range.last + 1) } ?: bare)
    val dependency =
        type == "deps" ||
            scope == "deps" ||
            DEPENDENCY_HEADING.containsMatchIn(heading) ||
            DEPENDENCY_LINE.containsMatchIn(text)
    val upkeep = type in UPKEEP_PREFIXES || UPKEEP_LINE.containsMatchIn(text) || CODE_TALK.containsMatchIn(raw)
    val kind =
        when {
            dependency -> Kind.DEPENDENCY
            upkeep -> Kind.UPKEEP
            else -> Kind.CHANGE
        }
    return text.takeIf { it.length >= SHORTEST_LINE && it.any(Char::isLetter) }?.let { Change(it, kind) }
}

// credits, links, issue numbers and markdown marks taken out
private fun plainWords(raw: String): String =
    raw
        .replace(CREDIT_IN_BRACKETS, "")
        .replace(CREDIT, "")
        .replace(IMAGE, "")
        .replace(LINK, "$1")
        .replace(REFERENCE, "")
        .replace(URL, "")
        .replace(TRAILING_REFERENCE, "")
        .replace(STRONG_MARKS, "")
        .replace(STAR_EMPHASIS, "$1")
        .replace(LINE_EMPHASIS, "$1")
        .replace(LEADING_SYMBOLS, "")
        .trim()

private fun tidy(text: String): String {
    val trimmed =
        text
            .replace(PERSONAL_ASIDE, "")
            .replace(UNCLOSED_BRACKET, "")
            .replace(EMPTY_BRACKETS, "")
            .replace(SPACES, " ")
            .trim()
            .replace(FIRST_SENTENCE, "$1")
            .trimEnd(' ', ':', ',', ';', '-', '.')
            .replace(DANGLING, "")
    // "support Android 17" starts with a capital; a name like "microG" keeps its own
    val first = trimmed.substringBefore(' ')
    return if (first.none(Char::isUpperCase)) trimmed.replaceFirstChar(Char::uppercaseChar) else trimmed
}
