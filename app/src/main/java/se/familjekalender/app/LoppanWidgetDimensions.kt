package se.familjekalender.app

internal data class LoppanWidgetDimensions(val agendaDp: Int, val portraitDp: Int)

/** Compact calendar stack in dp. Budget from the actual home screen's grid cell size. */
internal fun loppanWidgetDimensions(
    hostWidth: Int,
    hostHeight: Int,
    eventCount: Int,
    footerRows: Int,
    hasHint: Boolean,
    hasPhoto: Boolean,
    rangeRows: Int,
): LoppanWidgetDimensions {
    val width = hostWidth.takeIf { it > 0 } ?: 340
    val height = hostHeight.takeIf { it > 0 } ?: 460
    val reserved = 151 + (if (footerRows > 0) 57 + 29 * footerRows else 0) +
        (if (hasHint) 34 else 0)
    val room = (height - reserved).coerceAtLeast(36)
    val rows = eventCount.coerceIn(1, 3)
    val naturalAgenda = 33 + 38 * rows + 12 * rangeRows.coerceIn(0, rows)
    // 932 x 469 in the approved design. Use centerCrop in XML so any
    // shorter resize crops instead of stretching the imported photo.
    val idealPortrait = if (hasPhoto) ((width - 24) / 2).coerceIn(0, 245) else 0
    val portrait = idealPortrait.coerceAtMost((room - minOf(naturalAgenda, 105) - 8).coerceAtLeast(0))
        .takeIf { it >= 70 } ?: 0
    val agenda = naturalAgenda.coerceAtMost((room - portrait - if (portrait == 0) 0 else 8).coerceAtLeast(36))
    return LoppanWidgetDimensions(agenda, portrait)
}
