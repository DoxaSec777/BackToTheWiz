package de.oxa.touchwiz.clock

/** Pure least-privilege policy for persistable document URI grants. */
object UriPermissionModel {
    /** Unknown/corrupt/locked stores are not evidence that a grant is unused. */
    fun releaseFromStores(candidates: Collection<String>, deskImages: () -> Collection<String>, alarmTones: () -> Collection<String>): List<String> =
        try { releasable(candidates, deskImages(), alarmTones()) } catch (_: Exception) { emptyList() }

    fun newlyAcquired(candidates: Collection<String>, persistedBefore: Collection<String>): List<String> =
        candidates.asSequence()
            .filter { it.startsWith("content://") }
            .filter { it !in persistedBefore }
            .distinct()
            .sorted()
            .toList()

    fun uncommittedReleasable(newlyAcquired: Collection<String>, deskImages: Collection<String>, alarmTones: Collection<String>): List<String> =
        releasable(newlyAcquired, deskImages, alarmTones)

    fun releasable(previous: Collection<String>, current: Collection<String>, alarmTones: Collection<String>): List<String> =
        previous.asSequence()
            .filter { it.startsWith("content://") }
            .filter { it !in current }
            .filter { it !in alarmTones }
            .distinct()
            .sorted()
            .toList()
}
