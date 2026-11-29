package com.geoguy89.refinersfire.game

import kotlinx.serialization.Serializable

const val ROWS = 8
const val COLS = 9
const val FORGE_CAPACITY = 3

/** Small deterministic RNG (SplitMix64) whose whole state is one Long, so games can be saved and resumed. */
@Serializable
data class Rng(var state: Long) {
    fun nextLong(): Long {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    fun nextInt(bound: Int): Int = ((nextLong() ushr 1) % bound).toInt()
}

@Serializable
data class GameState(
    val mode: GameMode,
    val difficulty: Difficulty,
    val board: Int,
    val cells: List<Piece?>,
    val gold: List<Boolean>,
    val current: Piece,
    val forge: Int = 0,
    /** Hints used on the current board: while any are, the forge can't cool below one level. */
    val hintsThisBoard: Int = 0,
    /** Stoke Duel: forge levels the rival stoked. Only clearing your own lines cools them, one level per line. */
    val stoked: Int = 0,
    /** Wrong placements tried on the current piece (probing for a legal square instead of using a hint). */
    val wrongTries: Int = 0,
    /** What lit each forge level, bottom first (for its colour). Older saves have none: those count as discards. */
    val forgeSources: List<ForgeSource> = emptyList(),
    /** A seeded piece order outside a match (Foresight, Manna), so the coming stones are known in advance. */
    val pieceSeed: Long? = null,
    /** Manna: the day (local date number) this run belongs to. */
    val mannaDay: Long? = null,
    /** The score after each stone, recorded for runs others can race (Manna, challenges); null when not recording. */
    val timeline: List<Long>? = null,
    /** Someone else's [timeline] to race, and whose it is. */
    val ghost: List<Long>? = null,
    val ghostName: String? = null,
    /** A puzzle: its number, the fixed stones (dealt in order), and the lines to clear (counted from [puzzleStartLines]). */
    val puzzleId: Int? = null,
    val puzzlePieces: List<Piece>? = null,
    val puzzleTarget: Int = 0,
    val puzzleStartLines: Int = 0,
    val score: Long = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val stonesPlaced: Int = 0,
    val linesCleared: Int = 0,
    val boardsCleared: Int = 0,
    val discards: Int = 0,
    val hintsUsed: Int = 0,
    val elapsedMillis: Long = 0,
    /** Time left to place the current piece (Time Trial only). */
    val pieceTimeLeftMillis: Long = 0,
    val gameOver: Boolean = false,
    val rng: Rng,
    /** 1v1 matches: both players draw from the same seeded sequence, so each gets the same pieces in the same order. */
    val matchSeed: Long? = null,
    val pieceIndex: Int = 0,
    /** Async challenge run: its id, the boards to clear, and the rival's name. */
    val challengeId: String? = null,
    val challengeBoards: Int = 0,
    val challengeRival: String? = null,
) {
    fun at(row: Int, col: Int): Piece? = cells[row * COLS + col]
    fun isGold(row: Int, col: Int): Boolean = gold[row * COLS + col]
    val goldCount: Int get() = gold.count { it }
    val boardEmpty: Boolean get() = cells.all { it == null }
    val rank: String get() = Ranks.rankFor(score)
    val multiplier: Int get() = GameEngine.multiplier(difficulty, mode)
    /** Iron Forge holds one level; everything else three. */
    val forgeCapacity: Int get() = if (mode == GameMode.IRON_FORGE) 1 else FORGE_CAPACITY
    /** The seed the pieces come from, if they come in a fixed order. */
    val seed: Long? get() = matchSeed ?: pieceSeed
    /** Puzzle: lines cleared so far towards the target. */
    val puzzleLines: Int get() = linesCleared - puzzleStartLines
    /** Puzzle: every stone has been dealt and used. */
    val puzzleExhausted: Boolean get() = puzzlePieces != null && pieceIndex > puzzlePieces.size
    /** Puzzle: stones still to play, counting the one in hand. */
    val puzzleStonesLeft: Int get() = puzzlePieces?.let { (it.size - pieceIndex + 1).coerceAtLeast(0) } ?: 0
    /** [forgeSources] padded to the forge level (older saves recorded none). */
    val forgeLevels: List<ForgeSource> get() =
        List((forge - forgeSources.size).coerceAtLeast(0)) { ForgeSource.DISCARD } + forgeSources.takeLast(forge)
}

/** A cleared line whose stones all share a symbol ([perfect]: and a colour too). */
data class LineBonus(val row: Int?, val col: Int?, val perfect: Boolean, val points: Long)

sealed interface GameEvent {
    data class Placed(val index: Int, val piece: Piece, val points: Long, val neighbors: Int) : GameEvent
    data class HammerUsed(val index: Int, val removed: Piece) : GameEvent
    data class LinesCleared(
        val rows: List<Int>,
        val cols: List<Int>,
        /** Pieces removed, keyed by cell index. */
        val removed: Map<Int, Piece>,
        val newlyGold: List<Int>,
        val points: Long,
        /** True if this clear went to cooling levels a rival stoked (Stoke Duel): it doesn't stoke them back. */
        val coolsStoke: Boolean = false,
        /** Same-symbol and same-symbol-and-colour lines in this clear. Included in [points]. */
        val bonuses: List<LineBonus> = emptyList(),
    ) : GameEvent
    data class BoardCleared(val completedBoard: Int, val points: Long, val stats: GameState) : GameEvent
    data class Discarded(val piece: Piece, val forgeLevel: Int, val timedOut: Boolean, val penalty: Long = 0) : GameEvent
    data class StreakMilestone(val streak: Int) : GameEvent
    data object ForgeEmptied : GameEvent
    data object GameOver : GameEvent
    data class NewPiece(val piece: Piece) : GameEvent
}

/**
 * The rules of Refiner's Fire. Holds the current [state] and mutates it in response to moves,
 * returning the events that happened so the UI can animate them.
 */
class GameEngine(state: GameState) {
    var state: GameState = state
        private set

    companion object {
        const val CORNERSTONE_CHANCE = 40 // one in N
        const val HAMMER_CHANCE = 38 // one in N
        const val MIN_PIECES_FOR_HAMMER = 4
        const val STREAK_MILESTONE = 10

        /** Base points for a placement, indexed by neighbour count (1-4). */
        private val LEAD_POINTS = longArrayOf(5, 5, 15, 30, 50)
        private val GOLD_POINTS = longArrayOf(1, 1, 2, 3, 4)
        const val LINE_POINTS = 50L
        const val SYMBOL_LINE_BONUS = 250L
        const val PERFECT_LINE_BONUS = 1000L
        const val BOARD_POINTS = 500L
        const val DISCARD_PENALTY = 10L
        const val MAX_HINTS_PER_BOARD = 2
        /** A recorded run never grows past this many stones (far beyond any real run). */
        const val MAX_TIMELINE = 800

        fun newGame(difficulty: Difficulty, mode: GameMode, seed: Long = kotlin.random.Random.nextLong()): GameEngine {
            val board = difficulty.startBoard
            return GameEngine(
                GameState(
                    mode = mode,
                    difficulty = difficulty,
                    board = board,
                    cells = List(ROWS * COLS) { null },
                    gold = List(ROWS * COLS) { false },
                    current = Piece.Cornerstone,
                    pieceTimeLeftMillis = pieceTimeLimit(mode, board),
                    rng = Rng(seed),
                    // Foresight shows what's coming, so its pieces follow a fixed sequence (like a match).
                    pieceSeed = if (mode == GameMode.FORESIGHT) seed else null,
                ),
            )
        }

        /** A 1v1 match: same seed on both devices, starting board by difficulty. Strategic unless [mode] says otherwise. */
        fun newMatch(difficulty: Difficulty, seed: Long, mode: GameMode = GameMode.STRATEGIC): GameEngine {
            val base = newGame(difficulty, if (mode == GameMode.TIME_TRIAL) GameMode.STRATEGIC else mode, seed).state
            return GameEngine(base.copy(matchSeed = seed, pieceSeed = null))
        }

        /**
         * Keep the forge's colour record in step with a new level. Added levels go on top with [added]. When it
         * cools, rival stokes beyond [stoked] go first, then the topmost level that's free to cool (a hint's level
         * is held while [hintHeld] is 1).
         */
        fun reconcileSources(
            before: GameState, newForge: Int, stoked: Int, hintHeld: Int, added: ForgeSource = ForgeSource.DISCARD,
        ): List<ForgeSource> {
            val list = before.forgeLevels.toMutableList()
            while (list.size < newForge) list += added
            while (list.size > newForge && list.count { it == ForgeSource.STOKE } > stoked) {
                list.removeAt(list.lastIndexOf(ForgeSource.STOKE))
            }
            while (list.size > newForge) {
                val hints = list.count { it == ForgeSource.HINT }
                val i = list.indices.reversed().firstOrNull { k ->
                    when (list[k]) {
                        ForgeSource.STOKE -> false
                        ForgeSource.HINT -> hints > hintHeld
                        else -> true
                    }
                } ?: list.lastIndex
                list.removeAt(i)
            }
            // Never show more stoked levels than the rules hold.
            var extra = list.count { it == ForgeSource.STOKE } - stoked
            for (k in list.indices.reversed()) {
                if (extra <= 0) break
                if (list[k] == ForgeSource.STOKE) { list[k] = ForgeSource.DISCARD; extra-- }
            }
            return list
        }

        /** The [index]th piece of a match's sequence. Depends only on the seed, the index and the board number. */
        fun matchPiece(seed: Long, index: Int, board: Int): Piece {
            val rng = Rng(seed xor (index.toLong() * -0x61c8864680b583ebL))
            rng.nextLong()
            if (rng.nextInt(HAMMER_CHANCE) == 0) return Piece.Hammer
            if (rng.nextInt(CORNERSTONE_CHANCE) == 0) return Piece.Cornerstone
            val cfg = BoardConfig.forBoard(board)
            return Piece.Stone(Glyph.entries[rng.nextInt(cfg.glyphs)], StoneColor.entries[rng.nextInt(cfg.colors)])
        }

        fun pieceTimeLimit(mode: GameMode, board: Int): Long =
            if (mode == GameMode.TIME_TRIAL) (16_000L - (board - 1) * 600L).coerceAtLeast(6_000L) else 0L

        /** Easy x1, Average x2, Hard x4; Time Trial doubles on top. */
        fun multiplier(difficulty: Difficulty, mode: GameMode): Int = difficulty.scoreMultiplier * mode.scoreMultiplier

        /** Base points for placing on a lead or gold square touching [neighbors] pieces. */
        fun placementPoints(onGold: Boolean, neighbors: Int): Long =
            (if (onGold) GOLD_POINTS else LEAD_POINTS)[neighbors.coerceIn(1, 4)]

        fun index(row: Int, col: Int) = row * COLS + col
        fun rowOf(index: Int) = index / COLS
        fun colOf(index: Int) = index % COLS

        fun neighbors(index: Int): List<Int> {
            val r = rowOf(index)
            val c = colOf(index)
            return buildList {
                if (r > 0) add(index(r - 1, c))
                if (r < ROWS - 1) add(index(r + 1, c))
                if (c > 0) add(index(r, c - 1))
                if (c < COLS - 1) add(index(r, c + 1))
            }
        }

        fun matches(a: Piece, b: Piece): Boolean = when {
            a is Piece.Cornerstone || b is Piece.Cornerstone -> true
            a is Piece.Stone && b is Piece.Stone -> a.color == b.color || a.glyph == b.glyph
            else -> false
        }
    }

    /** Whether [piece] may legally be played on the cell at [index]. */
    fun canPlay(piece: Piece, index: Int, s: GameState = state): Boolean {
        if (s.gameOver || s.puzzleExhausted) return false
        val occupant = s.cells[index]
        if (piece is Piece.Hammer) return occupant != null
        if (occupant != null) return false
        if (s.boardEmpty) return true
        val adjacent = neighbors(index).mapNotNull { s.cells[it] }
        if (adjacent.isEmpty()) return false
        return adjacent.all { matches(piece, it) }
    }

    fun validCells(piece: Piece = state.current): List<Int> =
        (0 until ROWS * COLS).filter { canPlay(piece, it) }

    fun hasAnyMove(): Boolean = (0 until ROWS * COLS).any { canPlay(state.current, it) }

    /** Place the current piece (or use the hammer) on [index]. Returns an empty list if the move is illegal. */
    fun play(index: Int): List<GameEvent> {
        val s = state
        val piece = s.current
        if (!canPlay(piece, index)) return emptyList()
        val events = mutableListOf<GameEvent>()
        val cells = s.cells.toMutableList()
        var score = s.score
        var streak = s.streak
        var stonesPlaced = s.stonesPlaced

        if (piece is Piece.Hammer) {
            val removed = cells[index]!!
            cells[index] = null
            events += GameEvent.HammerUsed(index, removed)
        } else {
            val neighborCount = neighbors(index).count { cells[it] != null }
            cells[index] = piece
            val pts = placementPoints(s.gold[index], neighborCount) * s.multiplier
            score += pts
            streak += 1
            stonesPlaced += 1
            events += GameEvent.Placed(index, piece, pts, neighborCount)
            if (streak % STREAK_MILESTONE == 0) events += GameEvent.StreakMilestone(streak)
        }
        val forgeFloor = if (s.hintsThisBoard > 0) 1 else 0
        var stoked = s.stoked
        var forge = (s.forge - 1).coerceAtLeast(minOf(maxOf(forgeFloor, stoked), s.forge))

        // Completed rows and columns.
        val fullRows = (0 until ROWS).filter { r -> (0 until COLS).all { c -> cells[index(r, c)] != null } }
        val fullCols = (0 until COLS).filter { c -> (0 until ROWS).all { r -> cells[index(r, c)] != null } }
        val gold = s.gold.toMutableList()
        var linesCleared = s.linesCleared
        if (fullRows.isNotEmpty() || fullCols.isNotEmpty()) {
            val clearIdx = buildSet {
                fullRows.forEach { r -> (0 until COLS).forEach { c -> add(index(r, c)) } }
                fullCols.forEach { c -> (0 until ROWS).forEach { r -> add(index(r, c)) } }
            }.sorted()
            val removed = clearIdx.associateWith { cells[it]!! }
            val newlyGold = clearIdx.filter { !gold[it] }
            clearIdx.forEach { cells[it] = null; gold[it] = true }
            val lines = fullRows.size + fullCols.size
            val bonuses = fullRows.mapNotNull { r -> lineBonus((0 until COLS).map { removed.getValue(index(r, it)) }, r, null, s.multiplier) } +
                fullCols.mapNotNull { c -> lineBonus((0 until ROWS).map { removed.getValue(index(it, c)) }, null, c, s.multiplier) }
            val pts = LINE_POINTS * lines * s.multiplier + bonuses.sumOf { it.points }
            score += pts
            linesCleared += lines
            events += GameEvent.LinesCleared(fullRows, fullCols, removed, newlyGold, pts, coolsStoke = s.stoked > 0, bonuses = bonuses)
            // Each cleared line cools one stoked level before anything else.
            val cooled = minOf(stoked, lines)
            stoked -= cooled
            forge = minOf(forge, s.forge - cooled).coerceAtLeast(maxOf(minOf(forgeFloor, s.forge), stoked))
            // A cleared line empties the forge -- unless it finished the board, which only lowers it one level.
            if (!gold.all { it }) {
                val floor = maxOf(forgeFloor, stoked)
                if (forge > floor) events += GameEvent.ForgeEmptied
                forge = minOf(forge, floor)
            }
        }

        var next = s.copy(
            cells = cells,
            gold = gold,
            forge = forge,
            forgeSources = reconcileSources(s, forge, stoked, hintHeld = forgeFloor),
            stoked = stoked,
            score = score,
            streak = streak,
            bestStreak = maxOf(s.bestStreak, streak),
            stonesPlaced = stonesPlaced,
            linesCleared = linesCleared,
        )

        if (gold.all { it }) {
            val pts = BOARD_POINTS * s.multiplier
            val completed = next.copy(score = next.score + pts, boardsCleared = next.boardsCleared + 1)
            events += GameEvent.BoardCleared(s.board, pts, completed)
            next = completed.copy(
                board = s.board + 1,
                hintsThisBoard = 0,
                cells = List(ROWS * COLS) { null },
                gold = List(ROWS * COLS) { false },
            )
        }

        next = withNextPiece(next).copy(pieceTimeLeftMillis = pieceTimeLimit(next.mode, next.board))
        state = next
        events += GameEvent.NewPiece(next.current)
        return events
    }

    /**
     * Throw the current piece into the forge. If the forge is already full, the game ends.
     * A voluntary discard costs points; a Time Trial timeout fills the forge without the penalty.
     * Throwing the hammer in costs nothing at all: no points, no place in the forge, no lost streak, and it can never
     * end the game. ([freeHammer] false is the rule before 2.8.0, when it still filled the forge; the puzzle
     * generator keeps it so every puzzle stays exactly as it was.)
     */
    fun discard(timedOut: Boolean = false, freeHammer: Boolean = true): List<GameEvent> {
        val s = state
        if (s.gameOver || s.puzzleExhausted) return emptyList()
        if (freeHammer && s.current is Piece.Hammer) {
            val next = withNextPiece(s).copy(pieceTimeLeftMillis = pieceTimeLimit(s.mode, s.board))
            state = next
            return listOf(GameEvent.Discarded(s.current, next.forge, timedOut), GameEvent.NewPiece(next.current))
        }
        val streak = if (s.current is Piece.Hammer && !timedOut) s.streak else 0
        if (s.forge >= s.forgeCapacity) {
            state = s.copy(gameOver = true, streak = streak, discards = s.discards + 1)
            return listOf(GameEvent.Discarded(s.current, s.forgeCapacity + 1, timedOut), GameEvent.GameOver)
        }
        val penalty = if (timedOut || s.current is Piece.Hammer) 0L else minOf(DISCARD_PENALTY * s.multiplier, s.score)
        val next = s.copy(
            forge = s.forge + 1, forgeSources = s.forgeLevels + ForgeSource.DISCARD,
            streak = streak, discards = s.discards + 1, score = s.score - penalty,
        )
        val withPiece = withNextPiece(next).copy(pieceTimeLeftMillis = pieceTimeLimit(s.mode, s.board))
        state = withPiece
        return listOf(GameEvent.Discarded(s.current, withPiece.forge, timedOut, penalty), GameEvent.NewPiece(withPiece.current))
    }

    /**
     * Bonus for a cleared line: every stone the same symbol, or the same symbol and colour. Wild stones count as a
     * match; a line needs at least two stones to qualify. Colour alone earns nothing.
     */
    private fun lineBonus(line: List<Piece>, row: Int?, col: Int?, multiplier: Int): LineBonus? {
        val stones = line.filterIsInstance<Piece.Stone>()
        if (stones.size < 2 || line.any { it is Piece.Hammer }) return null
        if (stones.any { it.glyph != stones[0].glyph }) return null
        val perfect = stones.all { it.color == stones[0].color }
        return LineBonus(row, col, perfect, (if (perfect) PERFECT_LINE_BONUS else SYMBOL_LINE_BONUS) * multiplier)
    }

    /** Stoke Duel: the opponent's cleared line raises our forge. Stoking a full forge past the top ends the game. */
    fun stoke(levels: Int): Int {
        val s = state
        if (s.gameOver) return 0
        val next = (s.forge + levels).coerceAtMost(s.forgeCapacity)
        state = s.copy(
            forge = next, stoked = s.stoked + (next - s.forge), gameOver = s.forge + levels > s.forgeCapacity,
            forgeSources = s.forgeLevels + List(next - s.forge) { ForgeSource.STOKE },
        )
        return next - s.forge
    }

    /** Reveal the legal squares for the current piece. Returns the squares (possibly none). */
    fun useHint(): List<Int> {
        val s = state
        if (s.gameOver || s.hintsThisBoard >= MAX_HINTS_PER_BOARD) return emptyList()
        // A hint stokes the forge: one level for the first on a board, two for the second (never past full). No
        // more than two per board. Until the board is cleared the forge can't cool below one level.
        val forge = (s.forge + s.hintsThisBoard + 1).coerceAtMost(s.forgeCapacity)
        state = s.copy(
            hintsUsed = s.hintsUsed + 1,
            forge = forge,
            forgeSources = s.forgeLevels + List(forge - s.forge) { ForgeSource.HINT },
            hintsThisBoard = s.hintsThisBoard + 1,
        )
        return validCells()
    }

    /** Advance clocks. In Time Trial, returns discard events if the current piece ran out of time. */
    fun tick(deltaMillis: Long): List<GameEvent> {
        val s = state
        if (s.gameOver) return emptyList()
        var next = s.copy(elapsedMillis = s.elapsedMillis + deltaMillis)
        if (s.mode == GameMode.TIME_TRIAL) {
            next = next.copy(pieceTimeLeftMillis = (s.pieceTimeLeftMillis - deltaMillis).coerceAtLeast(0))
            state = next
            if (next.pieceTimeLeftMillis == 0L) return discard(timedOut = true)
        }
        state = next
        return emptyList()
    }

    private fun withNextPiece(before: GameState): GameState {
        // Each stone that's dealt with (placed or melted) adds the score so far to the run's record.
        val s = if (before.timeline != null && before.timeline.size < MAX_TIMELINE) before.copy(timeline = before.timeline + before.score) else before
        // A puzzle deals its fixed stones in order; when they run out, the hand stays empty (marked by the index).
        s.puzzlePieces?.let { pieces ->
            return if (s.pieceIndex < pieces.size) s.copy(current = pieces[s.pieceIndex], pieceIndex = s.pieceIndex + 1, wrongTries = 0)
            else s.copy(pieceIndex = pieces.size + 1, wrongTries = 0)
        }
        val seed = s.seed ?: return s.copy(current = drawPiece(s), wrongTries = 0)
        // An empty board always gets the stone, without using up a piece of the shared sequence.
        if (s.boardEmpty) return s.copy(current = Piece.Cornerstone, wrongTries = 0)
        return s.copy(current = matchPiece(seed, s.pieceIndex, s.board), pieceIndex = s.pieceIndex + 1, wrongTries = 0)
    }

    /**
     * Register a tap on a square the current piece can't legally go: trying every square by hand shouldn't be a
     * free substitute for the Hint button. Every two wrong tries on a piece stoke the forge one level (as a hint
     * would); stoking a full forge ends the game.
     */
    fun registerMiss(): Boolean {
        val s = state
        if (s.gameOver) return false
        val tries = s.wrongTries + 1
        if (tries < 2) { state = s.copy(wrongTries = tries); return false }
        val forge = (s.forge + 1).coerceAtMost(s.forgeCapacity)
        state = s.copy(
            wrongTries = 0, forge = forge, gameOver = s.forge + 1 > s.forgeCapacity,
            forgeSources = s.forgeLevels + List(forge - s.forge) { ForgeSource.MISS },
        )
        return true
    }

    /** The next [n] stones after the current one, when the pieces come in a fixed order (Foresight); else none. */
    fun upcoming(n: Int = 3): List<Piece> {
        val s = state
        s.puzzlePieces?.let { return it.drop(s.pieceIndex).take(n) }
        val seed = s.seed ?: return emptyList()
        return (0 until n).map { k -> matchPiece(seed, s.pieceIndex + k, s.board) }
    }

    private fun drawPiece(s: GameState): Piece {
        val rng = s.rng
        // A fresh or accidentally emptied board always starts with the stone.
        if (s.boardEmpty) return Piece.Cornerstone
        val pieceCount = s.cells.count { it != null }
        if (pieceCount >= MIN_PIECES_FOR_HAMMER && rng.nextInt(HAMMER_CHANCE) == 0) return Piece.Hammer
        if (rng.nextInt(CORNERSTONE_CHANCE) == 0) return Piece.Cornerstone
        val cfg = BoardConfig.forBoard(s.board)
        return Piece.Stone(Glyph.entries[rng.nextInt(cfg.glyphs)], StoneColor.entries[rng.nextInt(cfg.colors)])
    }
}
