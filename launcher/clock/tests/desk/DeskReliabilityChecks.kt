package de.oxa.touchwiz.clock

private var assertions = 0
private fun verify(ok: Boolean, label: String) { assertions++; check(ok) { label } }

fun main() {
    for (raw in listOf(mapOf("calendar" to true), mapOf("color" to 2), mapOf("imageCount" to "1", "image0" to 42), mapOf("pendingPick" to false), mapOf("night" to null))) {
        verify(runCatching { DeskPrefsCodec.decode(raw) }.exceptionOrNull() is DeskDataException, "wrong-typed/null known raw prefs fail closed: $raw")
    }
    verify(DeskPrefsCodec.decode(mapOf("futureFlag" to true)) == DeskOptions(), "unknown typed metadata does not change legacy defaults")
    for (image in listOf("content:// ", "content:///no-authority", "content://photos/bad path", "content://photos/%GG")) {
        verify(runCatching { DeskPrefsCodec.decode(mapOf("imageCount" to "1", "image0" to image)) }.isFailure, "invalid content reference is never silently rewritten: $image")
    }
    verify(runCatching { DeskPrefsCodec.decode(mapOf("imageBogus" to "content://photos/old")) }.isFailure, "malformed image index cannot orphan its grant")
    val clazz = runCatching { Class.forName("de.oxa.touchwiz.clock.DeskPreferenceTransaction") }.getOrNull()
    verify(clazz != null, "Desk save needs a read-validate-write-readback-rollback transaction")
    val transaction = clazz!!.getField("INSTANCE").get(null)
    val method = clazz.getMethod("save", DeskOptions::class.java, kotlin.jvm.functions.Function0::class.java, kotlin.jvm.functions.Function1::class.java)
    fun save(value: DeskOptions, read: () -> Map<String, Any?>, write: (Map<String, Any?>) -> Boolean): Result<DeskOptions> =
        runCatching { method.invoke(transaction, value, read, write) as DeskOptions }
    val old = DeskPrefsCodec.encode(DeskOptions(wallpaper="gallery", images=listOf("content://photos/old"))) + mapOf("futureFlag" to true, "pendingPick" to "album")
    val next = DeskOptions(color=3)
    var raw: Map<String, Any?> = old
    var writes = 0
    val result = save(next, { raw }) { value -> writes++; raw=value; true }
    verify(result.getOrNull() == next, "successful save returns confirmed options")
    verify(raw["futureFlag"] == true && raw["pendingPick"] == "album", "save retains unknown typed metadata and pending picker mode")
    verify(!raw.containsKey("image0"), "successful explicit replacement removes old indexed reference")
    verify(writes == 1, "successful save needs no rollback")
    for (fault in listOf("commitFalse", "commitThrows", "readbackMismatch", "readbackThrows")) {
        raw = old; writes = 0
        val failed = save(next, { if (fault=="readbackThrows" && writes==1) error("read failure") else raw }) { value ->
            writes++; raw=value
            if (writes==1) when(fault) {
                "commitFalse" -> false
                "commitThrows" -> error("disk failure")
                "readbackMismatch" -> { raw=value + ("color" to "4"); true }
                else -> true
            } else true
        }
        verify(failed.isFailure, "$fault is reported, not accepted")
        verify(raw == old && writes == 2, "$fault restores exact previous prefs, references and metadata")
    }
    for (corrupt in listOf(old + ("analog" to "bad"), old + ("image0" to 123), old + ("pendingPick" to true))) {
        raw=corrupt; writes=0
        verify(save(next, {raw}) { value -> writes++;raw=value;true }.isFailure, "corrupt raw blocks save")
        verify(raw==corrupt && writes==0, "corrupt raw is never overwritten and image grants stay referenced")
    }
    raw=old; writes=0
    val rollbackFailed = save(next, {raw}) { value -> writes++;raw=value;false }
    verify(rollbackFailed.isFailure, "rollback failure is not reported as saved")
    val cause=rollbackFailed.exceptionOrNull()?.cause
    verify(cause?.suppressed?.isNotEmpty()==true, "failed rollback remains explicit for diagnosis")
    val recoveryClass=runCatching { Class.forName("de.oxa.touchwiz.clock.ClockUiRecovery") }.getOrNull()
    verify(recoveryClass!=null, "resume/ticker need tested failure-safe rendering")
    val recovery=recoveryClass!!.getField("INSTANCE").get(null)
    val resumeMethod=recoveryClass.methods.single { it.name=="resume" }
    val tickMethod=recoveryClass.methods.single { it.name=="tick" }
    val trace=mutableListOf<String>()
    val classify: (Exception)->Boolean = { it is DeskDataException }
    val banner: (Exception?)->Unit = { trace += "banner:${it?.message}" }
    val render: ()->Unit = { trace += "render" }
    val onError: (Exception)->Unit = { trace += "error:${it.message}" }
    fun resume(schedule: ()->Unit, paint: ()->Unit=render) {
        trace.clear();resumeMethod.invoke(recovery,schedule,classify,banner,paint,onError)
    }
    resume({trace += "schedule"})
    verify(trace==listOf("schedule","banner:null","render"), "successful resume always renders and clears old error")
    resume({trace += "schedule";error("schedule failed")})
    verify(trace==listOf("schedule","banner:schedule failed","render"), "schedule failure keeps UI usable with banner")
    resume({trace += "schedule";throw DeskDataException("corrupt")})
    verify(trace==listOf("schedule","error:corrupt"), "corrupt scheduling data renders explicit error, not empty body")
    resume({}, {throw DeskDataException("broken view")})
    verify(trace==listOf("banner:null","error:broken view"), "corrupt render becomes error screen")
    trace.clear()
    tickMethod.invoke(recovery, {throw DeskDataException("tick store")}, onError)
    verify(trace==listOf("error:tick store"), "ticker store failure cannot escape main looper")
    trace.clear()
    tickMethod.invoke(recovery, {trace += "tick"}, onError)
    verify(trace==listOf("tick"), "healthy ticker stays usable")
    val timeClass=runCatching { Class.forName("de.oxa.touchwiz.clock.ClockEditorTime") }.getOrNull()
    verify(timeClass!=null, "arrow editor needs tested 12/24-hour mapping")
    val time=timeClass!!.getField("INSTANCE").get(null)
    val displayHour=timeClass.methods.single { it.name=="displayHour" }
    val hour24=timeClass.methods.single { it.name=="hour24" }
    val changesPeriod=timeClass.methods.single { it.name=="changesPeriod" }
    for(h in 0..23) {
        for(is24 in listOf(true,false)) {
            val shown=displayHour.invoke(time,h,is24) as Int
            verify(shown in (if(is24)0..23 else 1..12), "hour $h display fits selected format")
            verify(hour24.invoke(time,shown,is24,h>=12)==h, "hour $h survives arrow picker save in format $is24")
        }
    }
    for((a,b,expected) in listOf(Triple(11,12,true),Triple(12,11,true),Triple(12,1,false),Triple(1,12,false),Triple(10,11,false))) {
        verify(changesPeriod.invoke(time,a,b,false)==expected, "12-hour period crossing $a->$b")
        verify(changesPeriod.invoke(time,a,b,true)==false, "24-hour arrows have no period crossing")
    }
    verify(runCatching { hour24.invoke(time,13,false,false) }.isFailure, "invalid 12-hour display is not persisted")
    verify(runCatching { hour24.invoke(time,24,true,false) }.isFailure, "invalid 24-hour display is not persisted")
    val layoutClass=runCatching { Class.forName("de.oxa.touchwiz.clock.ClockTimerLayout") }.getOrNull()
    verify(layoutClass!=null, "landscape timer requires compact original 2x6 keypad policy")
    val layout=layoutClass!!.getField("INSTANCE").get(null)
    val keys=layoutClass.methods.single { it.name=="keys" }
    @Suppress("UNCHECKED_CAST")
    val landscapeKeys=keys.invoke(layout,true) as List<List<String>>
    verify(landscapeKeys==listOf(listOf("1","2","3","4","5","del"),listOf("6","7","8","9","0","start")), "landscape follows original layout-land/timer.xml order")
    verify(landscapeKeys.flatten().filter { it.length==1 && it[0].isDigit() }.toSet()==(0..9).map(Int::toString).toSet(), "all ten landscape numeric keys remain reachable")
    verify(landscapeKeys.flatten().count {it=="start"}==1 && landscapeKeys.flatten().count {it=="del"}==1, "landscape includes exactly one start and delete")
    @Suppress("UNCHECKED_CAST")
    val portraitKeys=keys.invoke(layout,false) as List<List<String>>
    verify(portraitKeys==listOf(listOf("1","2","3"),listOf("4","5","6"),listOf("7","8","9"),listOf("","0","del")), "portrait keypad geometry/order unchanged")
    println("DeskReliabilityChecks: $assertions assertions passed")
}
