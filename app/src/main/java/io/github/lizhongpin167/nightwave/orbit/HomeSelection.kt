package io.github.lizhongpin167.nightwave.orbit

internal const val HOME_LIMIT = 7

// The first tile is always favourites. Never replace a missing manual choice with an unrelated list.
internal fun homeLists(rows:List<Row>, pins:List<String>?):List<Row> {
    val available=rows.filter { it.uri!=null }.distinctBy { it.uri }
    if(pins==null) return available.take(HOME_LIMIT)
    val index=available.associateBy { it.uri }
    return pins.distinct().mapNotNull { index[it] }.take(HOME_LIMIT)
}
