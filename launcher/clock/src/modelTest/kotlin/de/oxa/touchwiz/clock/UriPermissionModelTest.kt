package de.oxa.touchwiz.clock

private var assertions=0
private fun checkUri(value:Boolean,message:String) { assertions++;if(!value) error(message) }

fun main() {
    val toneA="content://provider/a"
    val toneB="content://provider/b"
    val nonUri="clock_alarm"
    checkUri(UriPermissionModel.releasable(listOf(toneA,toneB),listOf(toneB),emptyList())==listOf(toneA),"releases replaced URI")
    checkUri(UriPermissionModel.releasable(listOf(toneA),emptyList(),listOf(toneA)).isEmpty(),"keeps URI used by alarm")
    checkUri(UriPermissionModel.releasable(listOf(toneA,nonUri,toneA),emptyList(),emptyList())==listOf(toneA),"filters non-URI and duplicates")
    checkUri(UriPermissionModel.releasable(listOf(toneA),listOf(toneA),emptyList()).isEmpty(),"keeps URI used by desk")

    val imageA="content://provider/image-a"
    val imageB="content://provider/image-b"
    val imageC="content://provider/image-c"
    checkUri(
        UriPermissionModel.newlyAcquired(listOf(imageA,imageB,imageB,imageC,nonUri),listOf(imageA))==listOf(imageB,imageC),
        "tracks all new distinct content grants in a multi-select"
    )
    checkUri(
        UriPermissionModel.uncommittedReleasable(listOf(imageB,imageC),listOf(imageA),emptyList())==listOf(imageB,imageC),
        "failed desk save releases all newly acquired images"
    )
    checkUri(
        UriPermissionModel.uncommittedReleasable(listOf(imageA,imageB),listOf(imageA),listOf(imageB)).isEmpty(),
        "failed save preserves desk and alarm references"
    )
    checkUri(
        UriPermissionModel.releasable(listOf(toneA),emptyList(),emptyList())==listOf(toneA),
        "picker result without pending tone is immediately releasable"
    )
    checkUri(
        UriPermissionModel.releasable(listOf(toneA),listOf(imageA),listOf(toneA)).isEmpty(),
        "stale picker result preserves another saved alarm reference"
    )
    checkUri(
        UriPermissionModel.releasable(listOf(imageA),listOf(imageA),emptyList()).isEmpty(),
        "stale picker result preserves another desk reference"
    )
    val method = UriPermissionModel::class.java.methods.firstOrNull { it.name == "releaseFromStores" }
    checkUri(method != null, "grant cleanup requires both successful authoritative reads")
    fun releases(desk: () -> Collection<String>, alarm: () -> Collection<String>): List<*> =
        method!!.invoke(UriPermissionModel, listOf(toneA,toneB), desk, alarm) as List<*>
    checkUri(releases({emptyList()}, {emptyList()}) == listOf(toneA,toneB), "known unused grants can be released")
    checkUri(releases({listOf(toneA)}, {listOf(toneB)}).isEmpty(), "shared tone/image grants survive")
    checkUri(releases({error("corrupt desk")}, {emptyList()}).isEmpty(), "corrupt desk fails closed")
    checkUri(releases({emptyList()}, {error("corrupt alarms")}).isEmpty(), "corrupt alarms fail closed")
    checkUri(releases({listOf(toneA)}, {error("locked alarms")}).isEmpty(), "locked alarms cannot revoke even unrelated candidate")
    println("UriPermissionModel: $assertions assertions passed")
}
