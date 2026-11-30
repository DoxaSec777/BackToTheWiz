package de.oxa.touchwiz.clock

import java.time.*

private var count = 0
private fun test(name: String, body: () -> Unit) {
    val filter=System.getenv("BACKEND_TEST_FILTER")
    if (filter != null && !name.contains(filter)) return
    body(); count++; println("PASS $name")
}
private fun ms(value: String) = Instant.parse(value).toEpochMilli()
private fun eq(expected: Any?, actual: Any?) { check(expected == actual) { "expected <$expected>, actual <$actual>" } }
fun main() {
    test("one-off next is strictly future and disabled alarms have no due time") {
        val zone = ZoneId.of("Europe/Berlin")
        val s = AlarmSpec(hour=7, minute=30)
        eq(ms("2026-11-05T06:30:00Z"), AlarmMath.next(s, ms("2026-11-05T06:29:59Z"), zone))
        eq(ms("2026-11-06T06:30:00Z"), AlarmMath.next(s, ms("2026-11-05T06:30:00Z"), zone))
        eq(null, AlarmMath.next(s.copy(enabled=false), 0, zone))
    }
    test("weekly masks, spring gaps and autumn once-per-local-time policy") {
        val z = ZoneId.of("Europe/Berlin")
        eq(ms("2026-11-09T06:30:00Z"), AlarmMath.next(AlarmSpec(hour=7,minute=30,days=1), ms("2026-11-05T00:00:00Z"), z))
        eq(ms("2026-03-29T01:30:00Z"), AlarmMath.next(AlarmSpec(hour=2,minute=30),ms("2026-03-28T23:00:00Z"),z))
        // Select the earlier offset; after that occurrence, do not ring twice in the overlap.
        eq(ms("2026-10-26T01:30:00Z"), AlarmMath.next(AlarmSpec(hour=2,minute=30),ms("2026-10-25T00:45:00Z"),z))
    }
    test("one-time weekday consumption removes only the fired weekday") {
        val z = ZoneId.of("Europe/Berlin")
        val s = AlarmSpec(days=1 or 8, weekly=false)
        val consumed = AlarmMath.consumed(s, ms("2026-11-05T06:00:00Z"), z)
        eq(1, consumed.days); eq(true, consumed.enabled)
        eq(false, AlarmMath.consumed(consumed,ms("2026-11-09T06:00:00Z"),z).enabled)
        eq(false, AlarmMath.consumed(AlarmSpec(),ms("2026-11-05T06:00:00Z"),z).enabled)
        eq(s.copy(weekly=true),AlarmMath.consumed(s.copy(weekly=true),ms("2026-11-05T06:00:00Z"),z))
    }
    test("reschedule preserves persisted snooze, one main and smart prealarm") {
        val now=ms("2026-11-05T06:00:00Z"); val z=ZoneId.of("UTC")
        val s=AlarmSpec(id=1,hour=7,smartMinutes=15)
        val snooze=RingEvent("alarm:1:old",1,now-60_000,now+10_000,"snooze",1,s)
        val planned=AlarmMath.plan(listOf(s),listOf(snooze),emptyList(),now,z)
        eq(3,planned.size); check(snooze in planned)
        eq(now+45*60_000,planned.single{it.phase=="smart"}.dueMs)
        eq(now+60*60_000,planned.single{it.phase=="main"}.dueMs)
        val ringing=planned.single{it.phase=="smart"}.copy(startedMs=now)
        val again=AlarmMath.plan(listOf(s),planned,listOf(ringing),now+46*60_000,z)
        eq(0,again.count{it.phase=="smart"}); eq(1,again.count{it.phase=="main"})
    }
    test("simultaneous queue retains both alarms and upgrades smart without duplicating") {
        val a=RingEvent("a",1,1000,500,"smart",spec=AlarmSpec(id=1,snoozeEnabled=true),startedMs=500)
        val b=RingEvent("b",2,1000,1000,"main",spec=AlarmSpec(id=2),startedMs=1000)
        val q=RingMath.merge(RingMath.merge(emptyList(),a),b)
        eq(listOf("a","b"),q.map{it.key})
        val upgraded=RingMath.merge(q,a.copy(phase="main",dueMs=1000,startedMs=1000))
        eq(2,upgraded.size); eq("main",upgraded[0].phase)
        val snoozed=RingMath.snoozed(upgraded[0],2_000)!!
        eq(302_000L,snoozed.dueMs);eq(1,snoozed.snoozeCount)
        eq(null,RingMath.snoozed(snoozed.copy(snoozeCount=3),3_000))
    }
    test("private names and content URIs never enter direct-boot core") {
        val s=AlarmSpec(id=42,name="Privater Name",tone="content://private/tone",smartTone="content://private/smart")
        val core=s.directBootCore()
        eq("",core.name); eq("clock_alarm",core.tone); eq("clock_smart_fairy",core.smartTone)
        eq("cp_tone",s.copy(tone="cp_tone").directBootCore().tone)
        eq(100, s.copy(name="x".repeat(120)).checked().name.length)
        check(runCatching { s.copy(hour=24).checked() }.isFailure)
        check(runCatching { s.copy(snoozeMinutes=4).checked() }.isFailure)
        check(runCatching { s.copy(smartMinutes=2).checked() }.isFailure)
    }
    test("stopwatch survives process death, pauses, resumes and caps cumulative laps") {
        var s=StopwatchMath.start(StopwatchState(),1000,7)
        eq(2500L,StopwatchMath.elapsed(s,3500,7))
        s=StopwatchMath.pause(s,3500,7)
        eq(2500L,StopwatchMath.elapsed(s,8000,7))
        s=StopwatchMath.start(s,8000,7)
        val lapped=StopwatchMath.lap(s,9000,7)!!
        eq(listOf(3500L),lapped.laps)
        eq(null,StopwatchMath.lap(lapped.copy(laps=List(999){it.toLong()}),9500,7))
        eq(lapped,StopwatchMath.start(lapped,10000,7))
    }
    test("stopwatch reboot policy freezes at persisted checkpoint instead of guessing downtime") {
        val s=StopwatchMath.checkpoint(StopwatchMath.start(StopwatchState(),1000,7),6000,7)
        val recovered=StopwatchMath.recover(s,8)
        eq(false,recovered.running);eq(5000L,StopwatchMath.elapsed(recovered,200,8))
        eq(5000L,StopwatchMath.elapsed(s,200,8))
    }
    test("timer uses monotonic same-boot deadline despite wall clock jumps") {
        val s=TimerMath.start(60_000,1_000,100_000,7)
        eq(40_000L,TimerMath.remaining(s,21_000,9_000_000,7))
        val paused=TimerMath.pause(s,21_000,50_000,7)
        eq(false,paused.running);eq(40_000L,paused.remainingMs)
        val resumed=TimerMath.resume(paused,30_000,80_000,7)
        eq(30_000L,TimerMath.remaining(resumed,40_000,0,7))
        eq(0L,TimerMath.remaining(resumed,90_000,0,7))
        check(runCatching { TimerMath.start(0,0,0,7) }.isFailure)
    }
    test("timer reboot recovers using wall deadline once then returns to elapsed time") {
        val s=TimerMath.start(60_000,1_000,100_000,7)
        val recovered=TimerMath.recover(s,200,130_000,8)
        eq(30_000L,recovered.remainingMs);eq(8,recovered.bootCount)
        eq(20_000L,TimerMath.remaining(recovered,10_200,900_000,8))
        val expired=TimerMath.recover(s,200,170_000,8)
        eq(0L,expired.remainingMs)
    }
    test("smart prealarm increases per-player gain and respects silent/vibrate policy") {
        val e=RingEvent("a",1,600_000,0,"smart",spec=AlarmSpec(volume=7,smartMinutes=10,kind="both"),startedMs=1)
        check(kotlin.math.abs(RingMath.gain(e,0,false,true)-0.05f)<0.0001)
        check(kotlin.math.abs(RingMath.gain(e,300_000,false,true)-0.2f)<0.0001)
        check(RingMath.gain(e,599_999,false,true)<0.351f)
        eq(1f,RingMath.gain(e.copy(phase="main"),600_000,false,true))
        eq(0f,RingMath.gain(e,300_000,true,false))
        eq(0f,RingMath.gain(e.copy(spec=e.spec.copy(kind="vibrate")),300_000,false,true))
        eq(false,RingMath.vibrates(e,false,true))
        eq(true,RingMath.vibrates(e.copy(phase="main"),false,true))
        eq(false,RingMath.vibrates(e.copy(phase="main"),true,false))
    }
    test("dismiss removes only targeted simultaneous alarm and expiry is bounded") {
        val e=RingEvent("a",1,600_000,0,"smart",spec=AlarmSpec(),startedMs=1000)
        val q=listOf(e,e.copy(key="b",alarmId=2))
        eq(listOf("b"),RingMath.dismiss(q,"a").map{it.key})
        eq(false,RingMath.expired(e,1_199_999));eq(true,RingMath.expired(e,1_200_000))
        eq(true,RingMath.expired(e.copy(phase="main"),601_000))
        eq("dismiss",RingMath.volumeCommand("snooze",false))
        eq("none",RingMath.volumeCommand("none",true))
    }
    test("silence survives persisted event snapshots and reboot is only cleared once") {
        val e=RingEvent("a",1,1000,1000,spec=AlarmSpec(kind="both"),startedMs=1000,silenced=true)
        eq(0f,RingMath.gain(e,2000,false,true));eq(false,RingMath.vibrates(e,false,true))
        eq(emptyList<RingEvent>(),RingMath.afterBoot(listOf(e),7,8))
        eq(listOf(e),RingMath.afterBoot(listOf(e),8,8))
    }
    test("dismissing a weekly smart prealarm cannot recreate its main alarm") {
        val now=ms("2026-11-05T06:45:00Z")
        val spec=AlarmSpec(id=8,hour=7,days=8,weekly=true,smartMinutes=15)
        val skipped="alarm:8:${ms("2026-11-05T07:00:00Z")}"
        val plan=AlarmMath.plan(listOf(spec),emptyList(),emptyList(),now,ZoneId.of("UTC"),setOf(skipped))
        eq(ms("2026-11-12T07:00:00Z"),plan.single{it.phase=="main"}.occurrenceMs)
        check(plan.none{it.key==skipped})
    }
    test("catalog assigns unique ids, enforces 10 alarms and permits updates at cap") {
        val full=(1L..10L).map { AlarmSpec(id=it) }
        eq(11L,AlarmMath.assignId(emptyList(),AlarmSpec(),11).id)
        eq(11L,AlarmMath.assignId(full.dropLast(1),AlarmSpec(),11).id)
        check(runCatching { AlarmMath.assignId(full,AlarmSpec(),11) }.isFailure)
        check(runCatching { AlarmMath.assignId(full,AlarmSpec(id=888),11) }.isFailure)
        eq(10L,AlarmMath.assignId(full,AlarmSpec(id=10),11).id)
    }
    test("snooze atomically moves only the targeted occurrence from ring queue to pending") {
        val a=RingEvent("a",1,1000,1000,spec=AlarmSpec(id=1,snoozeEnabled=true),startedMs=1000)
        val b=a.copy(key="b",alarmId=2)
        val future=a.copy(key="future",occurrenceMs=9000,dueMs=9000)
        val stopped=RingMath.stop(listOf(a,b),listOf(a,future),a,true,2000)
        eq(listOf("b"),stopped.rings.map{it.key})
        eq(listOf("future","a"),stopped.events.map{it.key})
        eq("snooze",stopped.events.last().phase)
        val dismissed=RingMath.stop(listOf(a,b),stopped.events,a,false,2000)
        eq(listOf("future"),dismissed.events.map{it.key})
    }
    test("a waiting simultaneous main alarm cannot expire before it has played") {
        val waiting=RingEvent("waiting",2,1000,1000,spec=AlarmSpec(id=2),startedMs=0)
        eq(false,RingMath.expired(waiting,9_000_000))
        eq(true,RingMath.expired(waiting.copy(startedMs=1000),601_000))
    }
    test("simultaneous selection keeps current equal-priority alarm and main preempts smart") {
        val a=RingEvent("a",1,1000,1000,spec=AlarmSpec(id=1),startedMs=1000)
        val b=a.copy(key="b",alarmId=2,startedMs=0)
        eq("a",RingMath.select(listOf(b,a),"a")?.key)
        eq("b",RingMath.select(listOf(b),"a")?.key)
        eq("b",RingMath.select(listOf(a.copy(phase="smart"),b),"a")?.key)
        eq(null,RingMath.select(emptyList(),null))
    }
    test("stale smart timeout cannot delete its occurrence after main-phase upgrade") {
        val old=RingEvent("a",1,1000,500,"smart",spec=AlarmSpec(id=1),startedMs=500)
        val main=old.copy(phase="main",dueMs=1000,startedMs=1000)
        val next=RingMath.stop(listOf(main),emptyList(),old,false,2000)
        eq(listOf(main),next.rings)
    }
    test("S Duos alarm defaults use 0..7 volume and disabled snooze") {
        val s=AlarmSpec()
        val e=RingEvent("default",s.id,0,0,spec=s)
        eq(7,s.volume)
        eq(0,s.smartMinutes)
        eq(3,s.copy(smartMinutes=3).checked().smartMinutes)
        eq("clock_smart_serenity",s.copy(smartTone="clock_smart_serenity").checked().smartTone)
        eq(null,RingMath.snoozed(e,0))
        check(runCatching { s.copy(volume=8).checked() }.isFailure)
        check(runCatching { s.copy(smartMinutes=1).checked() }.isFailure)
    }
    test("S Duos silent mode suppresses sound but retains vibration") {
        val e=RingEvent("silent",1,0,0,spec=AlarmSpec(kind="sound",volume=7))
        eq(0f,RingMath.gain(e,0,true,false))
        eq(true,RingMath.vibrates(e,true,true))
    }
    test("default alarm settings ring audibly while the phone is silent or vibrating") {
        val e=RingEvent("silent-default",1,0,0,spec=AlarmSpec(kind="sound",volume=7))
        eq(true,AlarmDefaults.SOUND_IN_SILENT)
        eq(true,AlarmDefaults.VIBRATE_IN_SILENT)
        eq(1f,RingMath.gain(e,0,true,AlarmDefaults.SOUND_IN_SILENT))
        eq(0f,RingMath.gain(e.copy(spec=e.spec.copy(kind="vibrate")),0,true,AlarmDefaults.SOUND_IN_SILENT))
    }
    test("planning drops orphaned and disabled snoozes and delivery validation is fail closed") {
        val now=ms("2026-11-05T06:00:00Z")
        val enabled=AlarmSpec(id=1,snoozeEnabled=true)
        val disabled=AlarmSpec(id=2,enabled=false,snoozeEnabled=true)
        val kept=RingEvent("alarm:1:snooze",1,now,now+300_000,"snooze",1,enabled)
        val orphan=RingEvent("alarm:99:snooze",99,now,now+300_000,"snooze",1,enabled)
        val staleDisabled=RingEvent("alarm:2:snooze",2,now,now+300_000,"snooze",1,disabled)
        val plan=AlarmMath.plan(listOf(enabled,disabled),listOf(kept,orphan,staleDisabled),emptyList(),now,ZoneId.of("UTC"))
        check(kept in plan)
        check(orphan !in plan)
        check(staleDisabled !in plan)
        check(AlarmMath.acceptsDelivery(kept,enabled))
        check(!AlarmMath.acceptsDelivery(kept,disabled))
        check(!AlarmMath.acceptsDelivery(staleDisabled,disabled))
        check(!AlarmMath.acceptsDelivery(kept,null))
        // A disabled current alarm invalidates even a previously persisted snooze.
        check(!AlarmMath.acceptsDelivery(kept,enabled.copy(enabled=false)))
    }
    test("one-time alarm does not recreate its main event while ringing or snoozed") {
        val now=ms("2026-11-05T06:00:00Z")
        val spec=AlarmSpec(id=7,hour=7,snoozeEnabled=true)
        val main=RingEvent("alarm:7:${now}",7,now,now,"main",spec=spec,revision=spec.revision)
        eq(0,AlarmMath.plan(listOf(spec),emptyList(),listOf(main),now,ZoneId.of("UTC")).count { it.alarmId == 7L })
        val snooze=RingMath.snoozed(main,now)!!
        val pending=AlarmMath.plan(listOf(spec),listOf(snooze),emptyList(),now,ZoneId.of("UTC"))
        eq(1,pending.count { it.phase == "snooze" })
        eq(0,pending.count { it.phase == "main" && it.alarmId == 7L })
        eq(0,AlarmMath.plan(listOf(spec),emptyList(),listOf(snooze),now,ZoneId.of("UTC")).count { it.phase == "main" && it.alarmId == 7L })
    }
    test("alarm revisions reject deliveries from the save/cancel gap") {
        val old=AlarmSpec(id=1,revision=4,snoozeEnabled=true)
        val updated=AlarmMath.revise(listOf(old),old.copy(hour=8),nextId=2)
        eq(5L,updated.revision)
        val stale=RingEvent("alarm:1:snooze",1,0,1,"snooze",1,old,revision=4)
        check(!AlarmMath.acceptsDelivery(stale,updated))
        check(AlarmMath.acceptsDelivery(stale.copy(revision=5),updated))
        eq(1L,AlarmMath.revise(emptyList(),AlarmSpec(id=1),2).revision)
    }
    test("stale ring dismissal cannot consume a newer saved alarm revision") {
        val old=AlarmSpec(id=21,revision=4,snoozeEnabled=true)
        val newer=old.copy(revision=5,hour=8)
        val stale=RingEvent("alarm:21:1000",21,1000,1000,"main",spec=old,revision=4)
        val current=stale.copy(spec=newer,revision=5)
        check(!AlarmMath.canConsume(stale,newer))
        check(AlarmMath.canConsume(current,newer))
        check(!AlarmMath.canConsume(stale.copy(phase="smart"),old))
    }
    test("smart one-time delivery keeps the main occurrence and does not consume it") {
        val now=ms("2026-11-05T06:00:00Z")
        val spec=AlarmSpec(id=17,hour=7,smartMinutes=15)
        val plan=AlarmMath.plan(listOf(spec),emptyList(),emptyList(),now,ZoneId.of("UTC"))
        val smart=plan.single { it.phase == "smart" }
        val after=AlarmMath.afterDelivery(smart,plan)
        check(after.any { it.phase == "main" && it.alarmId == spec.id })
        check(!AlarmMath.consumesOccurrence(smart))
        check(AlarmMath.consumesOccurrence(plan.single { it.phase == "main" }))
    }
    test("smart recurring delivery keeps the same main occurrence for rescheduling") {
        val now=ms("2026-11-05T06:00:00Z")
        val spec=AlarmSpec(id=18,hour=7,days=8,weekly=true,smartMinutes=15)
        val plan=AlarmMath.plan(listOf(spec),emptyList(),emptyList(),now,ZoneId.of("UTC"))
        val smart=plan.single { it.phase == "smart" }
        val after=AlarmMath.afterDelivery(smart,plan)
        val main=after.single { it.phase == "main" }
        eq(ms("2026-11-05T07:00:00Z"),main.occurrenceMs)
        eq(spec.revision,main.revision)
        check(spec.enabled)
    }
    test("corrupt persisted state models are rejected without fallback defaults") {
        check(runCatching { TimerState(5,6,false).checked() }.isFailure)
        check(runCatching { StopwatchState(laps=List(1000) { 0L }).checked() }.isFailure)
        val spec=AlarmSpec(id=23,revision=2)
        check(runCatching {
            RingEvent("alarm:23:1",23,1,1,spec=spec,revision=3).checked()
        }.isFailure)
        check(runCatching { AlarmSpec(id=23,volume=8).checked() }.isFailure)
    }
    test("fallback notification content uses only direct-boot event data") {
        val core=AlarmSpec(id=22,name="Privater Name").directBootCore()
        val event=RingEvent("alarm:22:1",22,1,1,spec=core)
        eq("Zum Beenden oder Schlummern öffnen",RingMath.notificationContent(event,1))
        eq("2 aktive Wecker",RingMath.notificationContent(event,2))
    }
    test("foreground promotion failures require the notification fallback") {
        eq(false,RingMath.foregroundFallbackNeeded(null))
        eq(true,RingMath.foregroundFallbackNeeded(RuntimeException("denied")))
    }
    test("smart snooze silences only the prealarm and keeps its original main") {
        val spec=AlarmSpec(id=40,smartMinutes=15,snoozeEnabled=true)
        val main=RingEvent("alarm:40:1000000",40,1_000_000,1_000_000,spec=spec)
        val smart=main.copy(phase="smart",dueMs=100_000,startedMs=100_000)
        eq(null,RingMath.snoozed(smart,200_000))
        val next=RingMath.stop(listOf(smart),listOf(main),smart,true,200_000)
        eq(listOf(main),next.events)
        eq(emptyList<RingEvent>(),next.rings)
        // No new full-volume snooze event is created; automatic timeout remains nonconsuming.
        eq(emptyList<RingEvent>(),RingMath.stop(listOf(smart),listOf(main),smart,false,200_000).events)
        check(!AlarmMath.canStopConsume(smart,spec))
    }
    test("planning never rearms stale or wrong-zone main and snooze events") {
        val now=ms("2026-11-05T06:00:00Z"); val zone=ZoneId.of("UTC")
        val spec=AlarmSpec(id=41,hour=7,snoozeEnabled=true)
        for (phase in listOf("main","snooze")) {
            for (wrongZone in listOf(false,true)) {
                val due=if (wrongZone) now+60_000 else now-600_001
                val stale=RingEvent("alarm:41:$due",41,due,due,phase,if (phase == "snooze") 1 else 0,spec,
                    zone=if (wrongZone) "Europe/Berlin" else "UTC")
                val plan=AlarmMath.plan(listOf(spec),listOf(stale),emptyList(),now,zone)
                check(stale !in plan) { "rearmed $phase wrongZone=$wrongZone" }
                eq(now+3_600_000,plan.single { it.phase == "main" }.dueMs)
            }
        }
        val boundary=RingEvent("alarm:41:${now-600_000}",41,now-600_000,now-600_000,spec=spec)
        check(boundary in AlarmMath.plan(listOf(spec),listOf(boundary),emptyList(),now,zone))
        val snooze=boundary.copy(phase="snooze",snoozeCount=1)
        eq(listOf(snooze),AlarmMath.plan(listOf(spec),listOf(snooze),emptyList(),now,zone))
        // A stale definition or old-zone active entry must not block a new one-off main.
        eq(1,AlarmMath.plan(listOf(spec),emptyList(),listOf(boundary.copy(zone="Europe/Berlin")),now,zone).size)
    }
    test("unavailable main snooze becomes a consuming dismissal but stale targets do not") {
        val spec=AlarmSpec(id=42,snoozeEnabled=true,snoozeRepeats=1)
        val main=RingEvent("alarm:42:1000",42,1000,1000,spec=spec)
        val exhausted=main.copy(phase="snooze",snoozeCount=1)
        for (target in listOf(exhausted,main.copy(spec=spec.copy(snoozeEnabled=false)))) {
            val result=RingMath.stop(listOf(target),listOf(main),target,true,2000)
            eq(emptyList<RingEvent>(),result.rings)
            eq(emptyList<RingEvent>(),result.events)
            check(result.dismissed) { "unavailable snooze must report effective dismissal" }
            check(AlarmMath.canStopConsume(target,target.spec))
        }
        val pending=RingMath.stop(listOf(main),emptyList(),main,true,2000)
        eq(false,pending.dismissed)
        val stale=RingMath.stop(listOf(exhausted),emptyList(),main,true,2000)
        eq(listOf(exhausted),stale.rings)
        eq(false,stale.dismissed)
    }
    test("identifier allocation rejects corrupt counters and exhaustion without overflow") {
        for (counter in listOf(0L,-1L,Long.MIN_VALUE,Long.MAX_VALUE)) {
            check(runCatching { AlarmMath.assignId(emptyList(),AlarmSpec(),counter) }.isFailure) { "accepted counter $counter" }
        }
        check(runCatching { AlarmMath.assignId(listOf(AlarmSpec(id=Long.MAX_VALUE)),AlarmSpec(),1) }.isFailure)
        eq(Long.MAX_VALUE-1,AlarmMath.assignId(emptyList(),AlarmSpec(),Long.MAX_VALUE-1).id)
        eq(51L,AlarmMath.assignId(listOf(AlarmSpec(id=50)),AlarmSpec(),1).id)
    }
    test("checked events enforce identities and phase combinations but accept persisted key formats") {
        val spec=AlarmSpec(id=43,smartMinutes=15,snoozeEnabled=true)
        val main=RingEvent("alarm:43:1000000",43,1_000_000,1_000_000,spec=spec)
        eq(main,main.checked())
        eq("smart",main.copy(phase="smart",dueMs=100_000).checked().phase)
        eq("snooze",main.copy(phase="snooze",dueMs=1_300_000,snoozeCount=1).checked().phase)
        val timer=RingEvent("timer:-1:12345",Long.MIN_VALUE,2000,2000,
            spec=AlarmSpec(id=Long.MIN_VALUE),kind="timer")
        eq(timer,timer.checked())
        val isolated=RingEvent("test:1000:12345",-1000,2000,2000,spec=AlarmSpec(id=-1000),kind="test")
        eq(isolated,isolated.checked())
        for (bad in listOf(main.copy(key="alarm:44:1000000"),main.copy(key="alarm:43:1000001"),
            main.copy(key="arbitrary"),main.copy(phase="snooze"),main.copy(snoozeCount=1),
            timer.copy(phase="smart"),timer.copy(key="timer:x:12345"),timer.copy(alarmId=-1,spec=AlarmSpec(id=-1)),
            isolated.copy(phase="snooze",snoozeCount=1),isolated.copy(key="test:1001:12345"),
            main.copy(zone="not-a-zone"),main.copy(dueMs=-1))) {
            check(runCatching { bad.checked() }.isFailure) { "accepted invalid event $bad" }
        }
    }
    test("explicit smart dismissal consumes its occurrence while timeout preserves it") {
        val now=ms("2026-11-05T06:45:00Z"); val zone=ZoneId.of("UTC")
        for (days in listOf(0,8)) {
            val spec=AlarmSpec(id=44,hour=7,days=days,smartMinutes=15)
            val main=RingEvent("alarm:44:${now+900_000}",44,now+900_000,now+900_000,spec=spec)
            val smart=main.copy(phase="smart",dueMs=now)
            val stopped=RingMath.stop(listOf(smart),listOf(main),smart,false,now,explicitDismiss=true)
            eq(main.key,stopped.suppressedKey)
            check(AlarmMath.canStopConsume(smart,spec,explicitDismiss=true))
            val after=AlarmMath.consumed(spec,smart.occurrenceMs,zone)
            eq(days != 0,after.enabled)
            val plan=AlarmMath.plan(listOf(after),stopped.events,stopped.rings,now,zone,setOfNotNull(stopped.suppressedKey))
            check(plan.none { it.key == main.key }) { "explicit smart dismissal recreated discarded main" }
            check(!AlarmMath.canStopConsume(smart,spec))
            val timeout=RingMath.stop(listOf(smart),listOf(main),smart,false,now)
            eq(null,timeout.suppressedKey)
            check(AlarmMath.plan(listOf(spec),timeout.events,timeout.rings,now,zone).any { it.key == main.key && it.phase == "main" })
        }
    }
    test("late snooze action on an expired main is an effective consuming dismissal") {
        val spec=AlarmSpec(id=45,snoozeEnabled=true)
        val main=RingEvent("alarm:45:1000",45,1000,1000,spec=spec,startedMs=1000)
        val stopped=RingMath.stop(listOf(main),emptyList(),main,true,601_000)
        check(stopped.dismissed) { "expired snooze action must dismiss, not prolong an expired alarm" }
        eq(emptyList<RingEvent>(),stopped.events)
        check(AlarmMath.canStopConsume(main,spec))
        eq(null,RingMath.snoozed(main,601_000))
        // Queued but not yet played alarms retain their entire audible window.
        check(RingMath.snoozed(main.copy(startedMs=0),601_000) != null)
    }
    test("original smart snooze affordance never creates or postpones a full-volume event") {
        val now=ms("2026-11-05T06:45:00Z");val zone=ZoneId.of("UTC")
        for (days in listOf(0,8)) {
            val spec=AlarmSpec(id=46,hour=7,days=days,smartMinutes=15,snoozeEnabled=true)
            val main=RingEvent("alarm:46:${now+900_000}",46,now+900_000,now+900_000,spec=spec)
            val smart=main.copy(phase="smart",dueMs=now)
            check(RingMath.canSnooze(smart,now)) { "original smart snooze affordance missing" }
            check(!RingMath.canSnooze(smart.copy(spec=spec.copy(snoozeEnabled=false)),now))
            eq(null,RingMath.snoozed(smart,now))
            val result=RingMath.stop(listOf(smart),listOf(main),smart,true,now)
            eq(listOf(main),result.events)
            eq(emptyList<RingEvent>(),result.rings)
            eq(false,result.dismissed)
            eq(null,result.suppressedKey)
            eq(listOf(main),AlarmMath.plan(listOf(spec),result.events,result.rings,now,zone))
        }
    }
    println("BACKEND MODEL TESTS: $count passed")
}
