package com.geoguy89.refinersfire

import com.geoguy89.refinersfire.audio.SilentAudio
import com.geoguy89.refinersfire.data.HighScore
import com.geoguy89.refinersfire.data.MemoryKeyValueStore
import com.geoguy89.refinersfire.data.Settings
import com.geoguy89.refinersfire.data.Store
import com.geoguy89.refinersfire.game.Difficulty
import com.geoguy89.refinersfire.game.GameEngine
import com.geoguy89.refinersfire.game.GameMode
import com.geoguy89.refinersfire.game.LifetimeStats
import com.geoguy89.refinersfire.net.Friend
import com.geoguy89.refinersfire.net.ScoreDto
import com.geoguy89.refinersfire.ui.GameViewModel
import com.geoguy89.refinersfire.ui.Overlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A score is never lost, however the player leaves the game; and friends' all-time bests can be seen. */
class SavedScoresTest {

    private val kv = MemoryKeyValueStore()
    private val store = Store(kv).also { it.saveSettings(Settings(playerName = "Ann", nameChosen = true)) }
    private val easy = Difficulty.EASY to GameMode.STRATEGIC
    private fun game(points: Long) = GameEngine.newGame(Difficulty.EASY, GameMode.STRATEGIC, 1L).state.copy(score = points)
    private fun hs(points: Long, t: Long) = HighScore("Ann", points, "Dross", 1, Difficulty.EASY, GameMode.STRATEGIC, t)
    private fun reopened() = Store(kv).loadHighScores().map { it.score }

    @Test
    fun leavingTheAppOnTheGameOverScreenKeepsTheScore() {
        val vm = GameViewModel(store, SilentAudio)
        vm.loadForPreview(game(21_500).copy(forge = 3))
        vm.discard()
        assertTrue((vm.overlay as Overlay.GameOver).newBest)
        vm.onAppBackground()
        assertEquals(listOf(21_500L), reopened())
    }

    @Test
    fun closingTheGameOverScreenSavesItOnce() {
        val vm = GameViewModel(store, SilentAudio)
        vm.loadForPreview(game(21_500).copy(forge = 3))
        vm.discard()
        vm.onBack()
        assertNull(vm.overlay)
        vm.startNewGame(Difficulty.EASY, GameMode.STRATEGIC)
        assertEquals(listOf(21_500L), reopened())
    }

    @Test
    fun startingOverKeepsTheAbandonedGamesScore() {
        store.saveGame(game(21_500))
        GameViewModel(store, SilentAudio).startNewGame(Difficulty.HARD, GameMode.STRATEGIC)
        assertEquals(listOf(21_500L), reopened())
    }

    @Test
    fun aLostBestIsOfferedBackWithItsOwnDate() {
        val now = epochMillis()
        val then = now - 40 * 86_400_000L
        store.addHighScore(hs(13_000, now))
        store.saveStats(LifetimeStats(bestScore = 21_500, highestBoard = 12))
        store.saveAchievements(mapOf("rank-20000" to then))
        val vm = GameViewModel(store, SilentAudio)
        vm.onFrame(1)
        assertEquals(Overlay.RestoreBest(21_500), vm.overlay)
        vm.restoreLostBest(Difficulty.EASY, GameMode.STRATEGIC)
        assertEquals(21_500L, vm.bestsByTable()[easy]?.score)
        assertEquals(then, vm.bestsByTable()[easy]?.epochMillis)
        assertEquals("this week's best is untouched", listOf(13_000L), store.loadWeekScores().map { it.score })
        val again = GameViewModel(Store(kv), SilentAudio)
        again.onFrame(1)
        assertNull("only once", again.overlay)
    }

    @Test
    fun nothingIsOfferedWhenTheBestIsStillBeingPlayed() {
        store.saveGame(game(21_500))
        store.saveStats(LifetimeStats(bestScore = 21_500))
        val vm = GameViewModel(store, SilentAudio)
        vm.onFrame(1)
        assertNull(vm.overlay)
    }

    @Test
    fun friendsPersonalBestsAreRankedWithMine() {
        store.addHighScore(hs(9_000, 5))
        fun dto(p: Long, m: GameMode) = ScoreDto("Bea", p, 1, Difficulty.EASY, m, 5)
        store.saveFriends(listOf(Friend("b", "Bea", scores = listOf(dto(16_000, GameMode.STRATEGIC), dto(12_000, GameMode.STRATEGIC), dto(700, GameMode.IRON_FORGE))), Friend("c", "Cy")))
        val all = GameViewModel(store, SilentAudio).personalBests()
        assertEquals(listOf("Bea", "You", "Cy"), all.map { it.name })
        assertEquals(16_000L, all[0].tables[easy]?.score)
        assertEquals(700L, all[0].tables[Difficulty.EASY to GameMode.IRON_FORGE]?.score)
        assertNull(all[2].top)
    }
}
