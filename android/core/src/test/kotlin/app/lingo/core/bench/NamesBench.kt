package app.lingo.core.bench

import app.lingo.core.speech.Lexicon
import app.lingo.core.talk.Names
import java.io.File

/**
 * How the app would have each name said, and how it would write it for a voice that reads letters: for tools/lab/names_spelled.py,
 * which listens to both.
 *
 * usage: NamesBench <lexicon.bin> <names.txt> <out.tsv>    name, sounds, whether it is said as at home or as English knows it, plain letters, spelled, spelled as one word
 */
object NamesBench {
    @JvmStatic
    fun main(a: Array<String>) {
        val lexicon = File(a[0]).inputStream().use(Lexicon::load)
        File(a[2]).printWriter().use { out ->
            for (n in File(a[1]).readLines().map { it.trim() }.filter { it.isNotEmpty() }) {
                val here = lexicon.find(Names.plain(n))?.pronunciations?.first()
                val own = Names.own(n)
                val p = own ?: here ?: Names.read(n) ?: continue
                out.println(listOf(n, p.sounds.joinToString(" ") { it.phone.name + (if (it.phone.isVowel) it.stress else "") }, if (own != null) "own" else if (here != null) "known" else "new", Names.plain(n), Names.spelled(p), Names.spelled(p, "")).joinToString("\t"))
            }
        }
    }
}
