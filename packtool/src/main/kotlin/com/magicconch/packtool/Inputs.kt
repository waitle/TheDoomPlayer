package com.magicconch.packtool

import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.pack.Sections
import java.io.File

/**
 * 입력 파일을 문서로 바꾼다.
 * - 내장 가이드 형식(`@category`, `@@ id | 제목 | 태그 | 응급`)의 md 는 그대로 여러 문서로 읽는다.
 * - 그 밖의 md/txt 는 파일 하나가 문서 하나다. 제목은 첫 `# ` 줄(없으면 파일 이름), 분류는 상위 폴더 이름.
 *   맨 앞의 `---` 머리말에 `title:`, `tags:`, `category:` 가 있으면 쓴다.
 * - PDF 는 [PdfInput], HTML 은 [HtmlInput] 으로 읽고 파일 하나가 문서 하나다. 글자 층이 없는 PDF·본문이 빈 HTML 은 [report] 로 알리고 건너뛴다.
 * 돌려주는 출처(입력 폴더 기준 상대 경로)의 폴더 부분이 팩의 분류 경로가 된다([com.magicconch.survival.kb.pack.PackBuilder.add]).
 * 긴 절은 [Sections.limit] 로 문단 경계에서 나눠 청크가 한 화면을 넘지 않게 한다.
 */
object Inputs {
    private val TEXT_EXT = setOf("md", "markdown", "txt")
    private val PDF_EXT = setOf("pdf")
    private val HTML_EXT = setOf("html", "htm", "xhtml")
    private val ALL_EXT = TEXT_EXT + PDF_EXT + HTML_EXT

    /** 건너뛴 파일을 표준 오류로 알린다. */
    val printSkipped: (File, String) -> Unit = { f, why -> System.err.println("  건너뜀: ${f.path} — $why") }

    fun articles(inputs: List<File>, maxChunkChars: Int, report: (File, String) -> Unit = printSkipped): Sequence<Pair<Article, String>> = sequence {
        // `a/b_c.md` 와 `a_b/c.md`, `guide.pdf` 와 `guide.html` 은 같은 키가 되는데 팩의 `docs.key` 는 UNIQUE 라 빌드가 통째로 죽는다.
        // 입력 순서(정렬된 경로)대로 먼저 온 쪽이 키를 갖고 뒤는 `_2`, `_3` 을 붙여 같은 입력이면 늘 같은 키가 나오게 한다.
        val taken = HashSet<String>()
        fun uniqueId(rel: String): String {
            val base = docId(rel)
            var id = base
            var n = 2
            while (!taken.add(id)) id = "${base}_${n++}"
            return id
        }
        for (root in inputs) {
            val files = if (root.isDirectory) root.walkTopDown().filter { it.isFile && it.extension.lowercase() in ALL_EXT }.sortedBy { it.path }.toList()
            else listOf(root)
            for (f in files) {
                val rel = if (root.isDirectory) f.relativeTo(root).path.replace('\\', '/') else f.name
                val list = when (f.extension.lowercase()) {
                    in PDF_EXT -> when (val r = PdfInput.read(f, uniqueId(rel), category(f, rel))) {
                        is PdfInput.Ok -> listOf(r.article)
                        is PdfInput.Skipped -> { report(f, r.reason); emptyList() }
                    }
                    in HTML_EXT -> listOfNotNull(HtmlInput.read(f, uniqueId(rel), category(f, rel)) ?: run { report(f, "본문이 없는 HTML"); null })
                    else -> {
                        val text = f.readText(Charsets.UTF_8)
                        if (isGuideFormat(text)) KnowledgeBase.parse(text) else listOf(plain(f, rel, text, uniqueId(rel)))
                    }
                }
                for (a in list) yield(a.copy(body = Sections.limit(a.body, a.title, maxChunkChars)) to rel)
            }
        }
    }

    /** 바로 위 폴더 이름. 입력 폴더 바로 아래 파일이면 `기타`. */
    private fun category(file: File, rel: String): String = file.parentFile?.name?.takeIf { rel.contains('/') } ?: "기타"

    /** 입력 폴더 기준 상대 경로에서 확장자를 떼고 경로 구분자 등을 `_` 로 바꾼 문서 키. */
    private fun docId(rel: String): String = rel.substringBeforeLast('.').replace(badIdChars, "_").trim('_').ifEmpty { "doc" }

    private fun isGuideFormat(text: String): Boolean = text.lineSequence().any { it.startsWith("@@ ") }

    private val frontMatter = Regex("^---\\s*\\n(.*?)\\n---\\s*\\n", RegexOption.DOT_MATCHES_ALL)
    private val badIdChars = Regex("[^A-Za-z0-9가-힣._-]+")

    private fun plain(file: File, rel: String, raw: String, id: String): Article {
        var text = raw
        val fm = HashMap<String, String>()
        frontMatter.find(text)?.let { m ->
            m.groupValues[1].lines().forEach { l ->
                val i = l.indexOf(':')
                if (i > 0) fm[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim().trim('"', '\'')
            }
            text = text.substring(m.range.last + 1)
        }
        val lines = text.lines()
        val titleLine = lines.indexOfFirst { it.startsWith("# ") }
        val title = fm["title"] ?: (if (titleLine >= 0) lines[titleLine].removePrefix("# ").trim() else file.nameWithoutExtension)
        val body = (if (titleLine >= 0) lines.filterIndexed { i, _ -> i != titleLine } else lines).joinToString("\n").trim()
        val category = fm["category"] ?: category(file, rel)
        val tags = fm["tags"]?.trim('[', ']')?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        return Article(id, title, category, tags, emergency = false, body = body)
    }
}
