// SPDX-FileCopyrightText: 2026 A'zamxo'ja Iskandarxo'jayev <aiskandarxojayev@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only

package uz.m1nex.nolaglauncher.domain.model

object HomeGrid {
    const val MIN = 2
    const val MAX = 12
    const val MAX_FAVOURITES = 5

    /** Icon size as a fraction of the grid cell. 1.0 fills the cell; lower values shrink the icon. */
    const val MIN_ICON_SCALE = 0.5f
    const val MAX_ICON_SCALE = 1f
    const val DEFAULT_ICON_SCALE = 1f

    val DEFAULT = GridConfig(columns = 4, rows = 5)

    val PRESETS = listOf(
        GridConfig(columns = 4, rows = 5),
        GridConfig(columns = 4, rows = 6),
        GridConfig(columns = 5, rows = 9)
    )
}
