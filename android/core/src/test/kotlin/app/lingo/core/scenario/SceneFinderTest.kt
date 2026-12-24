package app.lingo.core.scenario

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneFinderTest {
    private val finder = SceneFinder(TestData.book.situations.map { it to TestData.book.talk(it.id)!!.words } + TestData.groups.scenes.map { it.situation to it.words })
    private fun near(wish: String) = finder.near(wish, 4).map { it.title }

    @Test
    fun aWishFindsScenesLikeIt() {
        for ((wish, any) in listOf(
            "reunião sobre uma entrega atrasada" to listOf("O projeto atrasado", "Reunião de status", "Reagendando uma reunião", "O relatório parou no tempo"),
            "combinar com dois amigos como construir uma ponte num jogo" to listOf("O mundo de blocos"),
            "pedir comida num restaurante" to listOf("Pedindo no restaurante", "Você é o garçom"),
            "minha mala sumiu no aeroporto" to listOf("Mala perdida"),
            "estou com dor de cabeça e quero um remédio" to listOf("Na farmácia", "Consulta médica", "Você é o médico"),
            "entrevista para uma vaga" to listOf("Entrevista de emprego", "Você é o entrevistador", "Entrevista com duas pessoas"),
            "caçar um tesouro com os amigos" to listOf("Caça ao tesouro", "Ilha do tesouro"),
        )) assertTrue("$wish -> ${near(wish)}", near(wish).any { it in any })
    }

    @Test
    fun nothingLikeItIsNothing() {
        assertEquals(emptyList<String>(), near("xyzzy"))
        assertEquals(emptyList<String>(), near("quero falar com você"))
        assertEquals("accents, endings and capitals do not matter", SceneFinder.stems("Reuniões MÉDICAS"), SceneFinder.stems("reuniao medica"))
    }
}
