package org.jellyfin.androidtv.ui

/** The small labels that can be shown below the title of a guide cell, in display order. */
enum class GuideCellBadge { NEW, PREMIERE, REPEAT, RATING, HD }

/** Select the labels to show for a programme, given its flags and which indicators the user enabled. */
fun selectGuideCellBadges(
	isNew: Boolean,
	isPremiere: Boolean,
	isRepeat: Boolean,
	hasRating: Boolean,
	isHd: Boolean,
	showNew: Boolean,
	showPremiere: Boolean,
	showRepeat: Boolean,
	showHd: Boolean,
): List<GuideCellBadge> = buildList {
	if (showNew && isNew && (!showPremiere || !isPremiere)) add(GuideCellBadge.NEW)
	if (showPremiere && isPremiere) add(GuideCellBadge.PREMIERE)
	if (showRepeat && isRepeat) add(GuideCellBadge.REPEAT)
	if (hasRating) add(GuideCellBadge.RATING)
	if (showHd && isHd) add(GuideCellBadge.HD)
}
