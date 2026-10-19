package com.geoguy89.refinersfire.game

/**
 * Boards go by the metal being refined instead of a number, so a player who starts on Average isn't dropped onto
 * "Board 6". The stages run from raw ore to gold refined seven times (Psalm 12:6); past the last one the cycle starts
 * over with a Roman numeral ("Ore II").
 */
object BoardNames {
    val stages = listOf(
        "Ore", "Dross", "Slag", "Lead", "Tin", "Pewter", "Copper", "Bronze", "Brass", "Iron", "Steel", "Nickel",
        "Zinc", "Cobalt", "Silver", "Electrum", "Platinum", "Palladium", "Gold", "Fine Gold", "Pure Gold",
        "Crown Gold", "Burnished Gold", "Refined Seven Times",
    )

    /** The name for board [board] (1 = the first). */
    fun of(board: Int): String {
        val i = (board.coerceAtLeast(1) - 1)
        val lap = i / stages.size
        return stages[i % stages.size] + if (lap == 0) "" else " ${roman(lap + 1)}"
    }

    private fun roman(n: Int): String {
        var left = n
        val sb = StringBuilder()
        for ((v, s) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) {
            while (left >= v) { sb.append(s); left -= v }
        }
        return sb.toString()
    }
}
