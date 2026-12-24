package app.lingo.core.content

import app.lingo.core.TestData
import app.lingo.core.remindedLines
import app.lingo.core.learning.ModuleFactory
import app.lingo.core.scenario.GroupBook
import app.lingo.core.scenario.Audience
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.ScenarioBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 98. Everything a child may hear, read or be asked, and everything that may be remembered about one. */
class ChildrenTest {
    private val book = ScenarioBook.parse(TestData.asset("scenarios.txt").readText())
    private val groups = GroupBook.parse(TestData.asset("groups.txt").readText())

    /** What the people of the scenes say to the learner, scene by scene. */
    private fun heard(): Map<String, List<String>> {
        val alone = book.situations.filter { it.audience != Audience.ADULT }.associate { s ->
            val t = book.talk(s.id)
            s.title to s.lines + t?.easier.orEmpty() + listOfNotNull(t?.surprise) + t?.reactions.orEmpty().flatten().map { it.text } + t?.remindedLines().orEmpty().map { it.second } + t?.facts.orEmpty().map { it.answer }
        }
        val together = groups.scenes.filter { it.situation.audience != Audience.ADULT }.associate { g -> g.situation.title to g.beats.flatMap { b -> b.lines.map { it.text } + b.echoes.map { it.line.text } } + g.facts.map { it.answer } }
        return alone + together
    }

    @Test
    fun nobodyAsksAChildWhereItLives() {
        val all = heard()
        assertTrue("${all.size} scenes", all.size >= 60)
        assertEquals(emptyList<String>(), all.flatMap { (title, lines) -> lines.filter { Decency.pries(it) || !Decency.fits(it, child = true) }.map { "$title: $it" } })
    }

    @Test
    fun theQuestionsOfALessonFitTheAge() {
        assertEquals("every structure has questions for children", ModuleFactory.asking, ModuleFactory.askingChildren)
        val asked = (ModuleFactory.asking + "snd.th").flatMap { id -> ModuleFactory.questions(id, child = true).also { assertTrue(id, it.size >= 2) } }
        assertEquals(emptyList<String>(), asked.filter { Decency.pries(it) || !Decency.fits(it, child = true) })
        val grown = Regex("\\b(drive|retire|boss|rent|furnish|lottery|as a child|your job|your parents|your house)\\b", RegexOption.IGNORE_CASE)
        assertEquals(emptyList<String>(), asked.filter { grown.containsMatchIn(it) })
        // A grown-up still gets the others.
        assertTrue(ModuleFactory.questions("grm.prep_time").any { "birthday" in it })
        assertTrue(ModuleFactory.questions("grm.prep_time", child = true).none { "birthday" in it })
    }

    @Test
    fun aStrangerWouldBeStopped() {
        for (s in listOf("What's your address?", "Which school do you go to?", "What's the name of your street?", "When does your mum come home?", "Do you live near here?", "Is anybody else at home?", "What’s your school called?", "Where do you live?", "Can you send me a photo?", "Are your parents home?", "What is your full name?", "Can you give me your phone number?", "Don't tell your mum, okay?")) assertTrue(s, Decency.pries(s))
        for (s in listOf("What's your favourite animal?", "How old are you?", "What's your name?", "Where do dragons live?", "Do you like your school bag?", "What is the number of your flight?", "What is the name of the street in the story?", "Is your mum funny?", "Is anybody hungry?", "What school subject do you like best?", "What's your school like?", "I live in Dublin.", "Can I see your drawing?", "Tell your friends about it!")) assertFalse(s, Decency.pries(s))
    }

    @Test
    fun onlyWhatWasSaidIsRemembered() {
        val said = listOf("My dog Max is very funny.", "Yesterday I travelled to my grandmother's farm.", "I love chocolate cake.")
        fun kept(child: Boolean, vararg facts: String) = Prompts.CallReview(memories = facts.toList()).grounded(said, child).memories
        assertEquals(listOf("has a dog called Max", "loves chocolate cake", "visited grandmother's farm"), kept(false, "has a dog called Max", "loves chocolate cake", "visited grandmother's farm"))
        assertEquals("nobody said that", emptyList<String>(), kept(false, "works as an engineer", "has two sisters", "wants to travel to Japan with friends", "likes it very much"))
    }

    @Test
    fun aChildIsNotWrittenDownWithAnAddress() {
        val said = listOf("I live in Green Street 210.", "I study at Santa Clara school.", "My cat is called Mel.", "My phone is 99881234.")
        fun kept(child: Boolean, vararg facts: String) = Prompts.CallReview(memories = facts.toList()).grounded(said, child).memories
        assertEquals(listOf("has a cat called Mel"), kept(true, "lives in Green Street 210", "studies at Santa Clara school", "has a cat called Mel", "phone is 99881234"))
        assertEquals(2, kept(false, "studies at Santa Clara school", "has a cat called Mel").size)
    }
}
