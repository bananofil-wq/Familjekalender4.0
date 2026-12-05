package se.familjekalender.app

/**
 * Two 130 dp tiles plus a 10 dp gap. Larger Android text size leaves more
 * room for the translated tile names instead of forcing an extra column.
 */
internal fun widgetThemeColumnCount(availableWidthDp: Float, fontScale: Float): Int =
    if (availableWidthDp >= 270f + (fontScale - 1f).coerceAtLeast(0f) * 160f) 2 else 1
