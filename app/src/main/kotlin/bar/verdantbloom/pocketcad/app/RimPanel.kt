package bar.verdantbloom.pocketcad.app

import bar.verdantbloom.pocketcad.core.RimKind

val RimKind.label
    get() = when (this) {
        RimKind.TOP -> R.string.rim_top
        RimKind.BOTTOM -> R.string.rim_bottom
        RimKind.POCKET_OPENING -> R.string.rim_opening
        RimKind.POCKET_FLOOR -> R.string.rim_floor
        RimKind.BOSS_FOOT -> R.string.rim_foot
    }
