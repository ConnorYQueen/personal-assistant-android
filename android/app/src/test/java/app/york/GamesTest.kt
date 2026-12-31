package app.york

import app.york.Games.Do
import app.york.Games.Said
import org.junit.Assert.*
import org.junit.Test

class GamesTest {
    private fun count(game: Game, depth: Int): Long = if (depth == 0) 1 else game.moves.sumOf { if (depth == 1) 1L else count(game.after(it), depth - 1) }

    /** These counts are published for each game, so any mistake in the rules shows up as a different number. */
    @Test fun everyRuleOfChess() {
        assertEquals(listOf(20L, 400L, 8_902L, 197_281L), (1..4).map { count(Chess(), it) })
        assertEquals(listOf(48L, 2_039L, 97_862L), (1..3).map { count(Chess.from("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq -"), it) })
        assertEquals(listOf(14L, 191L, 2_812L, 43_238L), (1..4).map { count(Chess.from("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - -"), it) })
        assertEquals(listOf(6L, 264L, 9_467L), (1..3).map { count(Chess.from("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq -"), it) })
    }
    @Test fun everyRuleOfTheOthers() {
        assertEquals(listOf(7L, 49L, 302L, 1_469L, 7_361L, 36_768L), (1..6).map { count(Checkers(), it) })
        assertEquals(listOf(7L, 49L, 343L, 2_401L, 16_807L, 117_649L, 823_536L), (1..7).map { count(Four(), it) })
    }

    @Test fun findsTheWinAndNeverLosesTicTacToe() {
        assertEquals("rook to a8", Chess.from("6k1/5ppp/8/8/8/8/8/R5K1 w - -").let { it.say(Thinker().pick(it, 2)) })
        assertEquals("queen takes f7", Chess.from("r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq -").let { it.say(Thinker().pick(it, 1)) })
        repeat(6) { round -> var game: Game = TicTacToe(); val dice = kotlin.random.Random(round); val me = if (round % 2 == 0) 1 else -1
            while (game.result == null) game = game.after(if (game.turn == me) Thinker(dice).pick(game, 2) else game.moves.random(dice)); assertTrue(game.result == me || game.result == 0) }
        val four = listOf(3, 0, 3, 0, 3).fold<Int, Game>(Four()) { game, column -> game.after(game.moves.first { it.to % 7 == column }) }
        assertEquals("column 4", four.say(Thinker().pick(four, 1)))
    }
    @Test fun endsGames() {
        assertEquals(-1, Chess.from("rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq -").result)
        assertEquals(0, Chess.from("7k/5Q2/6K1/8/8/8/8/8 b - -").result); assertEquals(0, Chess.from("7k/8/6K1/8/8/8/8/8 b - -").result)
        var game: Game = Chess(); repeat(2) { for (move in listOf("knight f3", "knight f6", "knight g1", "knight g8")) game = game.after((Games.read(move, game, game.turn) as Said.Play).move) }; assertEquals(0, game.result)
    }

    @Test fun startsAGameWhenAsked() {
        for (said in listOf("want to play a game", "Do you want to play a game?", "let's play a game", "can we play a game together", "I'm bored", "what games can you play", "play a game with me")) assertEquals(said, Said.Which, Games.find(said, null, 1, 5_000_000))
        val expect = mapOf("let's play chess" to Game.Kind.CHESS, "play tic tac toe with me" to Game.Kind.TICTACTOE, "do you want to play checkers" to Game.Kind.CHECKERS, "Can we play Connect 4?" to Game.Kind.FOUR, "chess" to Game.Kind.CHESS)
        expect.forEach { (said, kind) -> Games.find("want to play a game", null, 1, 5_000_000); assertEquals(said, Said.Start(kind), Games.find(said, null, 1, 5_000_000)) }
        assertTrue(Games.find("let's play twenty questions", null, 1) is Said.Talk)
        for (other in listOf("who won the chess championship", "play Redbone by Childish Gambino", "play the Game of Thrones theme", "e4", "undo", "check my email", "when is the game", "what's the score of the game", "text Sam want to play a game", "remind me to play chess at 5")) assertNull(other, Games.find(other, null, 1, 9_000_000))
        assertEquals(Said.Start(Game.Kind.CHESS), Games.find("chess", null, 1, 90_000_000)); assertNull(Games.find("trivia", null, 1, 90_000_000))
        for (said in listOf("no let's play chess instead", "I'd rather play chess", "chess please", "let's do chess", "can we play chess instead", "I pick chess", "actually how about chess", "no, chess", "let's go with chess then", "how about a game of chess")) assertEquals(said, Said.Start(Game.Kind.CHESS), Games.find(said, null, 1, 90_000_000))
        for (other in listOf("no chess for me", "do you like chess")) { Games.offer(90_000_000); assertNull(other, Games.find(other, null, 1, 90_000_000)) }; Games.offer(0)
        for (said in listOf("I want to play a board game", "what other games do you have", "what games are there", "show me the games", "let's play some games", "can you play games with me", "what games do you have", "which games can we play", "what can we play", "I'm bored let's play a game", "okay let's play a different game".replace(" different", "nother").replace("a nother", "another"))) assertEquals(said, Said.Which, Games.find(said, null, 1, 90_000_000))
        for (other in listOf("play chess with Sam on Lichess", "how do I play chess", "open the Chess app and start a game", "search for chess sets", "is the game on", "what time is the game", "play the song Checkers", "chess or checkers", "don't play chess", "what games are on tonight", "what games are the Braves playing this week", "which games have the Lakers won", "text Sam what games are you bringing", "what board games should I get my nephew", "what games can I play on my Xbox", "no games")) assertNull(other, Games.find(other, null, 1, 90_000_000))
    }

    @Test fun understandsSpokenMoves() {
        fun chess(said: String, game: Game = Chess()) = (Games.find(said, game, 1) as Said.Play).move.let { game.name(it.from) + game.name(it.to) }
        assertEquals("e2e4", chess("e4")); assertEquals("e2e4", chess("pawn to E 4")); assertEquals("e2e4", chess("e2 to e4")); assertEquals("g1f3", chess("night to f3")); assertEquals("b1c3", chess("knight c three")); assertEquals("d2d4", chess("move my pawn to dee four"))
        val open = Chess.from("r3k2r/8/8/8/8/8/8/R3K2R w KQkq -"); assertEquals("e1g1", chess("castle kingside", open)); assertEquals("e1c1", chess("castle long", open))
        assertTrue((Games.find("rook to d1", Chess.from("4k3/8/8/8/8/8/4K3/R6R w - -"), 1) as Said.Say).text.startsWith("Which one"))
        val grow = Chess.from("8/P6k/8/8/8/8/8/K7 w - -"); assertEquals('q', (Games.find("a8", grow, 1) as Said.Play).move.promote); assertEquals('n', (Games.find("a8 and make it a knight", grow, 1) as Said.Play).move.promote)
        assertTrue(Games.find("e5", Chess(), 1) is Said.Say); assertTrue(Games.find("e4", Chess(), -1) is Said.Say)
        assertEquals(0, (Games.find("top left", TicTacToe(), 1) as Said.Play).move.to); assertEquals(4, (Games.find("the center please", TicTacToe(), 1) as Said.Play).move.to); assertEquals(7, (Games.find("bottom middle", TicTacToe(), 1) as Said.Play).move.to); assertEquals(5, (Games.find("put it on the right", TicTacToe(), 1) as Said.Play).move.to)
        assertEquals(2, (Games.find("drop it in column three", Four(), 1) as Said.Play).move.to % 7)
        assertEquals("c3d4", (Games.find("c3 to d4", Checkers(), 1) as Said.Play).move.let { Checkers().name(it.from) + Checkers().name(it.to) })
        assertEquals(Said.Steer(Do.UNDO), Games.find("take that back", Chess(), 1)); assertEquals(Said.Steer(Do.QUIT), Games.find("stop playing", Chess(), 1)); assertEquals(Said.Steer(Do.NEW), Games.find("play again", Chess(), 1))
        for (other in listOf("what's the weather", "text Sam I'm on my way", "turn it up", "set a timer for five minutes")) for (game in listOf(Chess(), TicTacToe(), Four(), Checkers())) assertNull(other, Games.find(other, game, 1))
    }
}
