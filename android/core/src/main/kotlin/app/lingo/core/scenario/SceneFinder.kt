package app.lingo.core.scenario

import java.text.Normalizer
import kotlin.math.ln

/**
 * The written scenes closest to what somebody asks for in Portuguese, for phones that cannot invent one. It compares words, not
 * meanings, so it offers a few and lets the learner choose.
 */
class SceneFinder(scenes: List<Pair<Situation, List<WordNote>>>) {
    private class Entry(val situation: Situation, val title: Set<String>, val rest: Set<String>)

    private val entries = scenes.map { (s, notes) -> Entry(s, stems(s.title), stems(s.mission + " " + s.domain.title + " " + notes.joinToString(" ") { it.portuguese })) }

    /** What few scenes have says more than what many have. */
    private val weight: Map<String, Double> = entries.flatMap { it.title + it.rest }.groupingBy { it }.eachCount().mapValues { ln(1.0 + entries.size / it.value.toDouble()) }

    /** Best first; empty when nothing fits. */
    fun near(wish: String, count: Int = 3): List<Situation> {
        val asked = stems(wish)
        val related = asked.flatMap { w -> families.filter { w in it }.flatten() }.toSet() - asked
        fun value(e: Entry): Double = asked.sumOf { w -> (weight[w] ?: 0.0) * if (w in e.title) 2.0 else if (w in e.rest) 1.0 else 0.0 } + related.sumOf { w -> (weight[w] ?: 0.0) * if (w in e.title) 0.8 else if (w in e.rest) 0.4 else 0.0 }
        return entries.map { it to value(it) }.filter { it.second > 1.0 }.sortedByDescending { it.second }.take(count).map { it.first.situation }
    }

    companion object {
        private val empty = "um uma uns umas o a os as de do da dos das com para pra por no na nos nas e ou que em ao aos meu minha meus minhas seu sua sobre como quero queria treinar conversar falar fazer ter ser estar esta numa num ele ela eu voce mais muito onde quando".split(' ').toSet()

        /** "Reuniões" and "reunião" are one word here, and so are "médico" and "medica". */
        internal fun stems(text: String): Set<String> = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").split(Regex("[^a-z]+")).filter { it.length > 2 && it !in empty }.map { it.take(5).trimEnd('s') }.toSet()

        private val families = listOf(
            "reuniao chefe gerente projeto prazo entrega atraso atrasada trabalho empresa colega equipe cliente relatorio dados", "emprego entrevista vaga curriculo candidato contratar", "medico doente dor consulta remedio farmacia hospital dentista saude",
            "viagem viajar aeroporto aviao voo mala bagagem hotel passaporte imigracao turista", "comida comer restaurante jantar almoco garcom cardapio pizza cafe lanche receita cozinhar", "loja comprar compras roupa preco desconto trocar presente mercado supermercado",
            "escola aula professor professora prova aluno colegio trabalho ciencias recreio", "jogo jogar blocos minecraft construir ponte castelo casa abrigo mundo", "corrida kart carro piloto pista", "tesouro mapa pirata ilha aventura busca procurar objeto mochila",
            "magia magico feitico dragao castelo heroi monstro", "computador internet celular telefone suporte tecnico quebrado aplicativo", "casa apartamento aluguel vizinho encanador conserto", "amigo amigos festa churrasco aniversario encontro combinar filme surpresa",
            "esporte futebol jogo time torcida academia treino surfe trilha", "animal cachorro gato passeio dinossauro safari bicho", "banco correio cabelo servico conta", "rua caminho perdido mapa endereco onibus trem taxi", "familia pai mae filho avo irmao crianca infancia",
        ).map { stems(it) }
    }
}
