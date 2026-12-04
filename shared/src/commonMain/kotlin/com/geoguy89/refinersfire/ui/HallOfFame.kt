package com.geoguy89.refinersfire.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geoguy89.refinersfire.formatDate
import com.geoguy89.refinersfire.game.BoardNames
import com.geoguy89.refinersfire.game.Difficulty
import com.geoguy89.refinersfire.game.GameMode
import com.geoguy89.refinersfire.game.Ranks
import com.geoguy89.refinersfire.gfx.Palette
import com.geoguy89.refinersfire.net.BoardKey
import com.geoguy89.refinersfire.net.LeaderboardEntry

/** A row of small toggle buttons; [selected] is highlighted. */
@Composable
private fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        for (o in options) {
            BrassButton(label(o), { onSelect(o) }, Modifier.weight(1f), dark = o != selected, fontSize = 13.sp, minHeight = 36.dp)
        }
    }
}

/** Gold, silver and bronze plates. */
private val medals = listOf(
    listOf(Color(0xFFFFF1A8), Color(0xFFF2C14E), Color(0xFF9A6A12)),
    listOf(Color(0xFFF4F6F8), Color(0xFFB8C0C8), Color(0xFF5E666E)),
    listOf(Color(0xFFF6CFA0), Color(0xFFC98A4A), Color(0xFF6E3E14)),
)
private val ink = Color(0xFF231505)

/**
 * The Hall of Fame: this week's ranking of every player's best, whatever the level or mode. It starts fresh when Saturday
 * night turns to Sunday (midnight US Eastern time), so there is always a board that can be won; each player's all-time records stay in [YourBestsPanel]. First place stands alone on a
 * gold plate, second and third sit side by side beneath it, then the rest in a quiet list. All-time bests, yours and
 * your friends', are a separate screen ([YourBestsPanel]).
 */
@Composable
fun HallOfFamePanel(vm: GameViewModel) {
    var tab by rememberSaveable { mutableStateOf(HallTab.GLOBAL) }
    val key = BoardKey(null, null, week = true)
    // The Global list is fetched as it's chosen; the server sends it with this player's rank.
    LaunchedEffect(tab) {
        if (tab == HallTab.GLOBAL) vm.online.fetchLeaderboard(key)
    }
    GamePanel("Hall of Fame", vm::pop, maxWidth = 560.dp) {
        // The web version can't reach other devices on the Wi-Fi, so it has no Nearby list.
        val tabs = (if (com.geoguy89.refinersfire.isWeb) HallTab.entries - HallTab.NEARBY else HallTab.entries) - HallTab.MINE
        Chips(tabs, tab, { it.label }) { vm.click(); tab = it }
        Text(
            "This week · resets Sat. midnight ET · ${weekLeftText(com.geoguy89.refinersfire.epochMillis())}",
            style = bodyStyle(12.sp, dim()), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        val rows = vm.hallRows(tab, week = true)
        if (rows.isEmpty()) {
            Text(
                when {
                    tab == HallTab.GLOBAL && !vm.online.reachable -> "Can't reach the game server right now."
                    tab == HallTab.GLOBAL -> "No one is on the Global board this week yet. Play a game to be first (Share Scores must be set to Global in Options)."
                    tab == HallTab.FRIENDS -> "No scores from you or your friends this week yet. Add friends from Friends & 1v1 to see their best here."
                    tab == HallTab.NEARBY -> "Nobody nearby yet. Scores appear when someone plays on the same Wi-Fi."
                    else -> "No names are inscribed this week yet.\nWill yours be the first?"
                },
                style = bodyStyle(), textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 12.dp),
            )
        }
        // On the Global board, tap a player for their card: add them, or challenge them.
        val board = vm.online.boards[key]?.players ?: vm.online.leaderboard
        fun entryFor(row: HallRow): LeaderboardEntry? =
            if (tab == HallTab.GLOBAL) board.firstOrNull { it.playerId == row.playerId } ?: vm.online.leaderboard.firstOrNull { it.playerId == row.playerId } else null

        if (rows.isNotEmpty()) Champion(vm, rows[0], entryFor(rows[0]))
        if (rows.size > 1) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (place in 1..2) {
                    val row = rows.getOrNull(place)
                    if (row != null) Runner(vm, place, row, entryFor(row), Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                }
            }
        }
        if (rows.size > 3) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                rows.drop(3).forEachIndexed { i, row -> HallRowLine(vm, i + 4, row, entryFor(row), shaded = i % 2 == 0) }
            }
        }
        // When the player isn't in the list shown, pin where they stand.
        val standing = vm.hallStanding(tab, week = true)
        if (standing != null && rows.none { it.isMe }) {
            Row(
                Modifier.fillMaxWidth().drawBehind {
                    drawRoundRect(Palette.gold.copy(alpha = 0.12f), cornerRadius = CornerRadius(10.dp.toPx()))
                    drawRoundRect(Palette.gold.copy(alpha = 0.5f), cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke(1.5f))
                }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("#${standing.rank}", style = bodyStyle(16.sp, Palette.goldLight, bold = true), modifier = Modifier.width(54.dp))
                Column(Modifier.weight(1f)) {
                    Text("You", style = bodyStyle(16.sp, bold = true))
                    Text("of ${standing.total} ${if (standing.total == 1) "player" else "players"}", style = bodyStyle(11.sp, dim()))
                }
                Text("${standing.best}", style = bodyStyle(18.sp, Palette.ledOrange, bold = true))
            }
        }
        if (tab == HallTab.NEARBY && vm.peers.any { it.direct }) {
            val n = vm.peers.count { it.direct }
            Text("Scores from $n nearby ${if (n == 1) "device" else "devices"}.", style = bodyStyle(12.sp, dim()), textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
            BrassButton("Personal Bests", { vm.click(); vm.push(Overlay.YourBests) }, Modifier.weight(1f), dark = true, fontSize = 15.sp)
            if (tab == HallTab.NEARBY && vm.peers.isNotEmpty()) BrassButton("Forget Nearby", vm::forgetNearbyScores, Modifier.weight(1f), dark = true, fontSize = 14.sp)
            BrassButton("Close", vm::pop, Modifier.weight(1f))
        }
    }
}

/** First place: a wide gold plate with the name large and the score larger. */
@Composable
private fun Champion(vm: GameViewModel, row: HallRow, entry: LeaderboardEntry?) {
    Column(
        Modifier.fillMaxWidth()
            .then(if (entry != null) Modifier.clickable { vm.click(); vm.push(Overlay.PlayerCard(entry)) } else Modifier)
            .drawBehind {
                val r = CornerRadius(16.dp.toPx())
                drawRoundRect(Color.Black.copy(alpha = 0.45f), topLeft = Offset(2f, 5f), size = size, cornerRadius = r)
                drawRoundRect(Brush.verticalGradient(medals[0], 0f, size.height), cornerRadius = r)
                drawRoundRect(Color.White.copy(alpha = 0.55f), cornerRadius = r, style = Stroke(2f))
            }
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("FIRST PLACE", style = bodyStyle(11.sp, ink.copy(alpha = 0.7f), bold = true))
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (vm.isFriend(row.playerId)) { FriendBadge(Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
            Text(if (row.isMe) "You" else row.score.name, style = bodyStyle(24.sp, ink, bold = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("${row.score.score}", style = bodyStyle(34.sp, ink, bold = true), maxLines = 1)
        Text("${Ranks.rankFor(row.score.score)} · ${formatDate(row.score.epochMillis)}", style = bodyStyle(12.sp, ink.copy(alpha = 0.75f)), maxLines = 1)
    }
}

/** Second and third place: silver and bronze plates, side by side. */
@Composable
private fun Runner(vm: GameViewModel, index: Int, row: HallRow, entry: LeaderboardEntry?, modifier: Modifier) {
    val colors = medals[index]
    Column(
        modifier
            .then(if (entry != null) Modifier.clickable { vm.click(); vm.push(Overlay.PlayerCard(entry)) } else Modifier)
            .drawBehind {
                val r = CornerRadius(14.dp.toPx())
                drawRoundRect(Color.Black.copy(alpha = 0.4f), topLeft = Offset(2f, 4f), size = size, cornerRadius = r)
                drawRoundRect(Brush.verticalGradient(colors, 0f, size.height), cornerRadius = r)
                drawRoundRect(Color.White.copy(alpha = 0.5f), cornerRadius = r, style = Stroke(1.5f))
            }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (index == 1) "SECOND" else "THIRD", style = bodyStyle(10.sp, ink.copy(alpha = 0.7f), bold = true))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (vm.isFriend(row.playerId)) { FriendBadge(Modifier.size(13.dp)); Spacer(Modifier.width(4.dp)) }
            Text(if (row.isMe) "You" else row.score.name, style = bodyStyle(16.sp, ink, bold = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("${row.score.score}", style = bodyStyle(22.sp, ink, bold = true), maxLines = 1)
        Text(Ranks.rankFor(row.score.score), style = bodyStyle(11.sp, ink.copy(alpha = 0.75f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Fourth place down: number, name with a quiet line beneath, score on the right; every other row lightly shaded. */
@Composable
private fun HallRowLine(vm: GameViewModel, place: Int, row: HallRow, entry: LeaderboardEntry?, shaded: Boolean) {
    val h = row.score
    Row(
        Modifier.fillMaxWidth()
            .then(if (entry != null) Modifier.clickable { vm.click(); vm.push(Overlay.PlayerCard(entry)) } else Modifier)
            .drawBehind { if (shaded) drawRoundRect(Color.White.copy(alpha = 0.06f), cornerRadius = CornerRadius(8.dp.toPx())) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$place", style = bodyStyle(15.sp, Palette.goldLight, bold = true), modifier = Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val friend = vm.isFriend(row.playerId)
                if (friend) {
                    FriendBadge(Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (row.isMe) "You" else h.name, style = bodyStyle(16.sp, bold = true), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                val tag = row.tag?.takeIf { !friend && !row.isMe }
                if (tag != null) Text("  · $tag", style = bodyStyle(11.sp, Palette.hint, bold = true), maxLines = 1)
            }
            Text("${Ranks.rankFor(h.score)} · ${formatDate(h.epochMillis)}", style = bodyStyle(11.sp, dim()), maxLines = 1)
        }
        if (entry == null && vm.canBefriend(row)) {
            BrassButton("+ Friend", { vm.addFriend(row.playerId!!) }, Modifier.width(92.dp), dark = true, fontSize = 12.sp, minHeight = 32.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text("${h.score}", style = bodyStyle(18.sp, Palette.ledOrange, bold = true))
    }
}

/**
 * All-time bests: one player's best score in every level and mode, over a ranking of you and your friends. Tap a name to
 * see that player's scores.
 */
@Composable
fun YourBestsPanel(vm: GameViewModel) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val everyone = vm.personalBests()
    // Back to the player's own if the chosen friend is gone.
    val shown = everyone.firstOrNull { it.playerId == chosen } ?: everyone.first { it.playerId == null }
    GamePanel("Personal Bests", vm::pop, maxWidth = 560.dp) {
        Text(if (shown.playerId == null) "Your Bests" else "${shown.name}'s Bests", style = bodyStyle(17.sp, Palette.goldLight, bold = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(
            Modifier.fillMaxWidth().drawBehind {
                drawRoundRect(Color.Black.copy(alpha = 0.25f), cornerRadius = CornerRadius(12.dp.toPx()))
                drawRoundRect(Palette.brass.copy(alpha = 0.45f), cornerRadius = CornerRadius(12.dp.toPx()), style = Stroke(1.5f))
            }.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1.3f))
                for (d in Difficulty.entries) Text(d.displayName, style = bodyStyle(12.sp, dim(), bold = true), textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
            for (m in GameMode.entries) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.displayName, style = bodyStyle(13.sp, Palette.parchment, bold = true), modifier = Modifier.weight(1.3f), maxLines = 1)
                    for (d in Difficulty.entries) {
                        val b = shown.tables[d to m]?.score
                        Text(
                            b?.toString() ?: "—",
                            style = bodyStyle(14.sp, if (b != null) Palette.ledOrange else dim(), bold = b != null),
                            textAlign = TextAlign.End, modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        if (shown.playerId == null) {
            val s = vm.stats
            Text(
                "Furthest: ${BoardNames.of(s.highestBoard.coerceAtLeast(1))} · Longest streak ${s.bestStreak} · Games ${s.gamesStarted}",
                style = bodyStyle(12.sp, dim()), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
        if (everyone.size > 1) {
            Text("You and your friends · tap a name", style = bodyStyle(12.sp, dim()), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth()) {
                everyone.forEachIndexed { i, p -> BestsLine(i + 1, p, selected = p.playerId == shown.playerId) { vm.click(); chosen = p.playerId } }
            }
        } else {
            Text("Add friends to see their personal bests here too.", style = bodyStyle(12.sp, dim()), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        BrassButton("Close", vm::pop, Modifier.fillMaxWidth())
    }
}

@Composable
private fun BestsLine(place: Int, p: PlayerBests, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .drawBehind { if (selected) drawRoundRect(Palette.gold.copy(alpha = 0.18f), cornerRadius = CornerRadius(8.dp.toPx())) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$place", style = bodyStyle(15.sp, Palette.goldLight, bold = true), modifier = Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = bodyStyle(16.sp, bold = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val t = p.top
            Text(
                if (t == null) "No scores yet" else "${t.difficulty.displayName} ${t.mode.displayName} · ${formatDate(t.epochMillis)}",
                style = bodyStyle(11.sp, dim()), maxLines = 1,
            )
        }
        Text(p.top?.score?.toString() ?: "—", style = bodyStyle(18.sp, Palette.ledOrange, bold = true))
    }
}

/** How long until the Hall of Fame starts fresh (Saturday midnight, US Eastern): "3 days left", "5 hours left", "less than an hour left". */
internal fun weekLeftText(now: Long): String {
    val left = com.geoguy89.refinersfire.data.Store.nextWeekStart(now) - now
    val hours = left / 3_600_000L
    return when {
        hours >= 48 -> "${hours / 24} days left"
        hours >= 24 -> "1 day left"
        hours >= 2 -> "$hours hours left"
        hours == 1L -> "1 hour left"
        else -> "less than an hour left"
    }
}
