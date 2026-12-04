package com.geoguy89.refinersfire.data

import com.geoguy89.refinersfire.ThemeId
import com.geoguy89.refinersfire.net.Account
import com.geoguy89.refinersfire.net.AsyncSubmitBody
import com.geoguy89.refinersfire.net.MannaSubmitBody
import com.geoguy89.refinersfire.net.ChatKeyPair
import com.geoguy89.refinersfire.net.ChatLine
import com.geoguy89.refinersfire.net.Friend
import com.geoguy89.refinersfire.game.Difficulty
import com.geoguy89.refinersfire.game.GameMode
import com.geoguy89.refinersfire.game.GameState
import com.geoguy89.refinersfire.game.LifetimeStats
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

@Serializable
data class Settings(
    val sfxVolume: Float = 0.8f,
    val musicVolume: Float = 0.5f,
    val haptics: Boolean = true,
    val theme: ThemeId = ThemeId.MODERN,
    /** Exchange own high scores with other copies of the game on the local network. */
    val lanShare: Boolean = true,
    /** Global: on the ranked leaderboard, open to challenges from other Global players, and scores passed on nearby. */
    val sharePlus: Boolean = true,
    /** Hide activity: the server keeps no record of when you play; friends see "Activity hidden". */
    val hideActivity: Boolean = false,
    /** Notifications for chats, challenges and friend requests when the game isn't on screen. */
    val notifications: Boolean = true,
    /** A notification when a friend gathers the day's Manna (only with [notifications] on). */
    val notifyManna: Boolean = true,
    /** Piece shapes from another theme; null matches the theme. */
    val pieceSet: ThemeId? = null,
    val playerName: String = "Refiner",
    /** The player has chosen their name (asked once, before anything else). */
    val nameChosen: Boolean = false,
    /** Look for a newer release when the game starts (Android). */
    val checkUpdates: Boolean = true,
    /** "Skip this version": don't offer this build again. */
    val skippedUpdateBuild: Int = 0,
    val difficulty: Difficulty = Difficulty.EASY,
    val mode: GameMode = GameMode.STRATEGIC,
)

@Serializable
data class HighScore(
    val name: String,
    val score: Long,
    val rank: String,
    val board: Int,
    val difficulty: Difficulty,
    val mode: GameMode,
    val epochMillis: Long,
)

/** One day's Manna, as this device gathered it. */
@Serializable
data class MannaResult(val day: Long, val score: Long, val boards: Int)

/**
 * High scores from another device: met directly on the local network ([direct]), or passed on by a Local+ player.
 * [open] means the owner is in Local+ and allows them to be passed on again.
 */
@Serializable
data class PeerScores(
    val deviceId: String,
    val scores: List<HighScore>,
    val lastSeen: Long,
    val playerId: String? = null,
    val direct: Boolean = true,
    val open: Boolean = false,
)

/** Minimal persistent string storage; SharedPreferences on Android, a properties file on desktop. */
interface KeyValueStore {
    fun get(key: String): String?
    /** Stores [value], or removes the key when it is null. */
    fun put(key: String, value: String?)
}

class MemoryKeyValueStore : KeyValueStore {
    private val map = HashMap<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
}

/** Settings, the hall of fame and the game in progress, stored as JSON. */
class Store(private val prefs: KeyValueStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun loadSettings(): Settings = decode("settings", Settings.serializer()) ?: Settings()
    fun saveSettings(s: Settings) = prefs.put("settings", json.encodeToString(Settings.serializer(), s))

    fun loadHighScores(): List<HighScore> = decode("scores", ListSerializer(HighScore.serializer())) ?: emptyList()

    /**
     * Adds the score if it makes its table (the top [MAX_SCORES] for its difficulty and mode), and keeps it as this
     * week's best for that table if it is. Returns its position in its table (0-based) or -1.
     */
    fun addHighScore(entry: HighScore): Int {
        val list = (loadHighScores() + entry)
            .groupBy { it.difficulty to it.mode }.values
            .flatMap { table -> table.sortedByDescending { it.score }.take(MAX_SCORES) }
            .sortedByDescending { it.score }
        prefs.put("scores", json.encodeToString(ListSerializer(HighScore.serializer()), list))
        // A restored older score belongs in the all-time table only: it must not push out this week's best.
        if (entry.epochMillis >= weekStart(com.geoguy89.refinersfire.epochMillis())) addWeekScore(entry)
        return list.filter { it.difficulty == entry.difficulty && it.mode == entry.mode }.indexOf(entry)
    }

    private fun addWeekScore(entry: HighScore) {
        val week = loadWeekScores().filter { it.difficulty != entry.difficulty || it.mode != entry.mode || it.score >= entry.score }
        val bestThisWeek = week.none { it.difficulty == entry.difficulty && it.mode == entry.mode }
        prefs.put("weekScores", json.encodeToString(ListSerializer(HighScore.serializer()), if (bestThisWeek) week + entry else week))
    }

    /** Whether [score] would make its table, or beat this week's best in it. */
    fun qualifies(score: Long, difficulty: Difficulty, mode: GameMode): Boolean {
        if (score <= 0) return false
        val table = loadHighScores().filter { it.difficulty == difficulty && it.mode == mode }
        val weekBest = loadWeekScores().firstOrNull { it.difficulty == difficulty && it.mode == mode }?.score ?: 0
        return table.size < MAX_SCORES || score > table.minOf { it.score } || score > weekBest
    }

    /** This week's best score in each table (weeks start Sunday 00:00 US Eastern time). */
    fun loadWeekScores(now: Long = com.geoguy89.refinersfire.epochMillis()): List<HighScore> {
        val start = weekStart(now)
        return (decode("weekScores", ListSerializer(HighScore.serializer())) ?: emptyList()).filter { it.epochMillis >= start }
    }

    /** What goes to the server: the best five in each table, plus this week's best in each. */
    fun scoresForUpload(): List<HighScore> =
        (loadHighScores().groupBy { it.difficulty to it.mode }.values.flatMap { t -> t.sortedByDescending { it.score }.take(5) } + loadWeekScores())
            .distinctBy { Triple(it.name, it.score, it.epochMillis) }

    /** Random id for this install, used to tell our own broadcasts from other devices'. */
    fun deviceId(): String = prefs.get("deviceId") ?: buildString {
        val r = kotlin.random.Random.Default
        repeat(16) { append("0123456789abcdef"[r.nextInt(16)]) }
    }.also { prefs.put("deviceId", it) }

    fun loadPeers(): List<PeerScores> = decode("peers", ListSerializer(PeerScores.serializer())) ?: emptyList()

    /**
     * Merge a neighbour's scores into what we already hold for that device (their top [MAX_SCORES]). Keeps the
     * [MAX_PEERS] most recently seen devices. Returns the new list.
     */
    fun mergePeer(
        deviceId: String,
        scores: List<HighScore>,
        now: Long,
        playerId: String? = null,
        direct: Boolean = true,
        open: Boolean = false,
    ): List<PeerScores> {
        val peers = loadPeers().toMutableList()
        val old = peers.firstOrNull { it.deviceId == deviceId }
        val merged = ((old?.scores ?: emptyList()) + scores)
            .distinctBy { Triple(it.name, it.score, it.epochMillis) }
            .sortedByDescending { it.score }
            .take(MAX_SCORES)
        peers.removeAll { it.deviceId == deviceId }
        peers += PeerScores(
            deviceId, merged, now,
            playerId = playerId ?: old?.playerId,
            direct = direct || old?.direct == true,
            // Consent is the owner's current choice when we hear it from them; a relayed copy can only confirm it.
            open = if (direct) open else (open || old?.open == true),
        )
        val kept = peers.sortedByDescending { it.lastSeen }.take(MAX_PEERS)
        prefs.put("peers", json.encodeToString(ListSerializer(PeerScores.serializer()), kept))
        return kept
    }

    /**
     * A best score this device counted but never entered in the tables (before 2.9.0 a finished game's score was dropped
     * if the app was left on the Game Over screen). Null until it has been looked for; 0 when there is nothing to restore.
     */
    fun loadLostBest(): Long? = prefs.get("lostBest")?.toLongOrNull()
    fun saveLostBest(score: Long) = prefs.put("lostBest", score.toString())

    fun clearPeers() = prefs.put("peers", null)

    /** This device's chat key pair. The private key is only ever stored here. */
    fun loadChatKey(): ChatKeyPair? = decode("chatKey", ChatKeyPair.serializer())
    fun saveChatKey(k: ChatKeyPair) = prefs.put("chatKey", json.encodeToString(ChatKeyPair.serializer(), k))

    fun loadChat(friendId: String): List<ChatLine> = decode("chat.$friendId", ListSerializer(ChatLine.serializer())) ?: emptyList()
    fun saveChat(friendId: String, lines: List<ChatLine>) =
        prefs.put("chat.$friendId", json.encodeToString(ListSerializer(ChatLine.serializer()), lines.takeLast(MAX_CHAT_LINES)))

    private val unreadSerializer = kotlinx.serialization.builtins.MapSerializer(String.serializer(), Int.serializer())

    fun loadUnread(): Map<String, Int> = decode("unread", unreadSerializer) ?: emptyMap()
    fun saveUnread(u: Map<String, Int>) = prefs.put("unread", json.encodeToString(unreadSerializer, u))

    fun loadStats(): LifetimeStats = decode("stats", LifetimeStats.serializer()) ?: LifetimeStats()
    fun saveStats(s: LifetimeStats) = prefs.put("stats", json.encodeToString(LifetimeStats.serializer(), s))

    /** Unlocked achievement ids and when. */
    fun loadAchievements(): Map<String, Long> = decode("achievements", achievementSerializer) ?: emptyMap()
    fun saveAchievements(a: Map<String, Long>) = prefs.put("achievements", json.encodeToString(achievementSerializer, a))
    private val achievementSerializer = kotlinx.serialization.builtins.MapSerializer(String.serializer(), Long.serializer())

    /** Unlocked ids the player hasn't looked at yet. */
    fun loadUnseenAchievements(): Set<String> = decode("achUnseen", kotlinx.serialization.builtins.SetSerializer(String.serializer())) ?: emptySet()
    fun saveUnseenAchievements(s: Set<String>) = prefs.put("achUnseen", json.encodeToString(kotlinx.serialization.builtins.SetSerializer(String.serializer()), s))

    /** An async challenge run in progress, kept apart from the single-player save. */
    fun loadChallengeGame(): GameState? = decode("challengeGame", GameState.serializer())
    fun saveChallengeGame(s: GameState?) = prefs.put("challengeGame", s?.let { json.encodeToString(GameState.serializer(), it) })

    /** Best stars earned on each puzzle (1-3), by puzzle number. */
    fun loadPuzzleStars(): Map<Int, Int> = decode("puzzleStars", puzzleSerializer) ?: emptyMap()
    fun savePuzzleStars(m: Map<Int, Int>) = prefs.put("puzzleStars", json.encodeToString(puzzleSerializer, m))
    private val puzzleSerializer = kotlinx.serialization.builtins.MapSerializer(Int.serializer(), Int.serializer())

    /** Today's Manna in progress (kept apart from the single-player save). */
    fun loadMannaGame(): GameState? = decode("mannaGame", GameState.serializer())
    fun saveMannaGame(s: GameState?) = prefs.put("mannaGame", s?.let { json.encodeToString(GameState.serializer(), it) })

    /** Every day's Manna this device gathered (for streaks and the title screen). */
    fun loadMannaHistory(): List<MannaResult> = decode("mannaHistory", ListSerializer(MannaResult.serializer())) ?: emptyList()
    fun addMannaResult(r: MannaResult) {
        val list = (loadMannaHistory().filter { it.day != r.day } + r).sortedBy { it.day }.takeLast(400)
        prefs.put("mannaHistory", json.encodeToString(ListSerializer(MannaResult.serializer()), list))
    }

    /** Manna results not yet confirmed by the server. */
    fun loadPendingManna(): List<MannaSubmitBody> = decode("pendingManna", ListSerializer(MannaSubmitBody.serializer())) ?: emptyList()
    fun savePendingManna(l: List<MannaSubmitBody>) = prefs.put("pendingManna", json.encodeToString(ListSerializer(MannaSubmitBody.serializer()), l))

    /** Finished runs whose result hasn't reached the server yet. */
    fun loadPendingResults(): List<AsyncSubmitBody> = decode("pendingResults", ListSerializer(AsyncSubmitBody.serializer())) ?: emptyList()
    fun savePendingResults(l: List<AsyncSubmitBody>) = prefs.put("pendingResults", json.encodeToString(ListSerializer(AsyncSubmitBody.serializer()), l))

    /** Challenge ids already announced (new challenge, or its result), so each is mentioned once. */
    fun loadAnnounced(): Set<String> = decode("announced", kotlinx.serialization.builtins.SetSerializer(String.serializer())) ?: emptySet()
    fun saveAnnounced(s: Set<String>) = prefs.put("announced", json.encodeToString(kotlinx.serialization.builtins.SetSerializer(String.serializer()), s.toList().takeLast(200).toSet()))

    fun loadAccount(): Account? = decode("account", Account.serializer())
    fun saveAccount(a: Account) = prefs.put("account", json.encodeToString(Account.serializer(), a))
    fun clearAccount() = prefs.put("account", null)

    /** Last known friends list, so the Friends Hall of Fame works offline. */
    fun loadFriends(): List<Friend> = decode("friends", ListSerializer(Friend.serializer())) ?: emptyList()
    fun saveFriends(f: List<Friend>) = prefs.put("friends", json.encodeToString(ListSerializer(Friend.serializer()), f))

    fun loadGame(): GameState? = decode("game", GameState.serializer())
    fun saveGame(state: GameState?) {
        prefs.put("game", if (state == null || state.gameOver) null else json.encodeToString(GameState.serializer(), state))
    }

    private fun <T> decode(key: String, ser: kotlinx.serialization.KSerializer<T>): T? = try {
        prefs.get(key)?.let { json.decodeFromString(ser, it) }
    } catch (e: Exception) {
        null
    }

    companion object {
        const val MAX_SCORES = 10
        const val MAX_PEERS = 50
        const val MAX_CHAT_LINES = 200
        private const val DAY_MS = 86_400_000L

        private const val HOUR_MS = 3_600_000L

        /**
         * The start of the Hall of Fame week containing [t]: Sunday 00:00 US Eastern time (the week ends as Saturday
         * night turns to Sunday), following daylight saving. Matches the server.
         */
        fun weekStart(t: Long): Long {
            val localDay = (t + easternOffset(t)).floorDiv(DAY_MS)
            val sunday = localDay - (localDay + 4).mod(7L)              // 1 January 1970 was a Thursday
            // Midnight there: try standard time, and use daylight time if it was in force (clocks change at 2 AM, so
            // a Sunday's midnight keeps Saturday's offset).
            val est = sunday * DAY_MS + 5 * HOUR_MS
            return if (isEasternDaylight(est)) est - HOUR_MS else est
        }

        /** When the week after the one containing [t] starts (a week across a clock change is an hour longer or shorter). */
        fun nextWeekStart(t: Long): Long = weekStart(weekStart(t) + 7 * DAY_MS + 12 * HOUR_MS)

        /** Eastern time minus UTC at [t]: -4 hours under daylight saving, else -5. */
        fun easternOffset(t: Long): Long = if (isEasternDaylight(t)) -4 * HOUR_MS else -5 * HOUR_MS

        /** US daylight saving: from the second Sunday of March, 2 AM EST, to the first Sunday of November, 2 AM EDT. */
        fun isEasternDaylight(t: Long): Boolean {
            val year = yearOf(t.floorDiv(DAY_MS))
            val start = nthSunday(year, 3, 2) * DAY_MS + 7 * HOUR_MS
            val end = nthSunday(year, 11, 1) * DAY_MS + 6 * HOUR_MS
            return t in start until end
        }

        /** Days since 1970-01-01 of the [n]th Sunday of [month] in [year]. */
        private fun nthSunday(year: Long, month: Int, n: Int): Long {
            val first = daysFromCivil(year, month, 1)
            return first + (-(first + 4)).mod(7L) + (n - 1) * 7L      // days forward to the first Sunday (Sunday = 0)
        }

        /** Days since 1970-01-01 of a calendar date (Howard Hinnant's algorithm). */
        private fun daysFromCivil(year: Long, month: Int, day: Int): Long {
            val y = if (month <= 2) year - 1 else year
            val era = y.floorDiv(400L)
            val yoe = y - era * 400
            val mp = (month + 9) % 12
            val doy = (153 * mp + 2) / 5 + day - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            return era * 146_097 + doe - 719_468
        }

        private fun yearOf(days: Long): Long {
            val z = days + 719_468
            val era = z.floorDiv(146_097L)
            val doe = z - era * 146_097
            val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            return yoe + era * 400 + if (mp >= 10) 1 else 0
        }
    }
}
