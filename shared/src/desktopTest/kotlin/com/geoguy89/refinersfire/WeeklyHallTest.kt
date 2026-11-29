package com.geoguy89.refinersfire

import com.geoguy89.refinersfire.audio.SilentAudio
import com.geoguy89.refinersfire.data.HighScore
import com.geoguy89.refinersfire.data.MemoryKeyValueStore
import com.geoguy89.refinersfire.data.Store
import com.geoguy89.refinersfire.game.Difficulty
import com.geoguy89.refinersfire.game.GameMode
import com.geoguy89.refinersfire.ui.GameViewModel
import com.geoguy89.refinersfire.ui.HallTab
import com.geoguy89.refinersfire.ui.weekLeftText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Hall of Fame ranks this week only; each player's all-time records stay in Your Bests. */
class WeeklyHallTest {

    private val day = 86_400_000L
    private fun score(points: Long, t: Long) = HighScore("Ann", points, "Dross", 1, Difficulty.EASY, GameMode.STRATEGIC, t)

    @Test
    fun lastWeeksRecordLeavesTheHallButStaysAPersonalBest() {
        val kv = MemoryKeyValueStore()
        val store = Store(kv)
        val now = epochMillis()
        store.addHighScore(score(16_000, now - 30 * day))      // the old record everyone had to beat
        store.addHighScore(score(900, now))                     // this week's game
        val vm = GameViewModel(Store(kv), SilentAudio)
        assertEquals(listOf(900L), vm.hallRows(HallTab.MINE, week = true).map { it.score.score })
        assertEquals(16_000L, vm.bestsByTable()[Difficulty.EASY to GameMode.STRATEGIC]?.score)
        // ...and it is the score to beat during a game at that level and mode (puzzles have none).
        val game = com.geoguy89.refinersfire.game.GameEngine.newGame(Difficulty.EASY, GameMode.STRATEGIC, 1L).state
        assertEquals(16_000L, vm.personalBestFor(game))
        assertEquals(0L, vm.personalBestFor(game.copy(mode = GameMode.IRON_FORGE)))
        assertEquals(null, vm.personalBestFor(game.copy(puzzleId = 3)))
    }

    @Test
    fun aModestScoreStillMakesAFreshWeek() {
        val store = Store(MemoryKeyValueStore())
        val now = epochMillis()
        repeat(10) { store.addHighScore(score(20_000L + it, now - 14 * day)) }
        assertTrue("there is no best this week yet", store.qualifies(50, Difficulty.EASY, GameMode.STRATEGIC))
    }

    @Test
    fun theHallSaysWhenItStartsFresh() {
        val reset = 1_795_928_400_000L               // Saturday 28 November 2026 at midnight, US Eastern
        assertEquals("7 days left", weekLeftText(reset - 7 * day))
        assertEquals("3 days left", weekLeftText(reset - 3 * day - 1))
        assertEquals("1 day left", weekLeftText(reset - day - 1))
        assertEquals("5 hours left", weekLeftText(reset - 5 * 3_600_000L))
        assertEquals("less than an hour left", weekLeftText(reset - 60_000L))
    }
}
