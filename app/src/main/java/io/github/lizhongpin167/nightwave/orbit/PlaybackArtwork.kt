package io.github.lizhongpin167.nightwave.orbit

// SDK samples can omit album art or refer to a relinked track. Match by URI only.
internal fun Now.withLibraryArt(previous:Now?, queue:List<Row>, detail:List<Row>?, saved:List<Row>?):Now {
    val id=row.uri ?: return this
    fun matches(other:String?)=other!=null && (other==id || other==original)
    val cached=previous?.row?.image?.takeIf {
        it.isNotBlank() && (matches(previous.row.uri) || matches(previous.original))
    }
    val image=row.image?.takeIf { it.isNotBlank() } ?: cached
        ?: sequenceOf(queue,detail,saved).filterNotNull().flatMap { it.asSequence() }
            .firstOrNull { matches(it.uri) && !it.image.isNullOrBlank() }?.image
        ?: return this
    return if(image==row.image)this else copy(row=row.copy(image=image))
}
