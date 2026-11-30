package de.oxa.touchwiz.clock

/** No Android runtime/stubs: the same focus retry policy used by the service. */
fun main() {
    var assertions=0
    fun expect(ok: Boolean,message: String) { check(ok) { message };assertions++ }
    val type=runCatching { Class.forName("de.oxa.touchwiz.clock.RingFocusRetry") }.getOrNull()
    expect(type != null,"permanent focus loss needs a generation-aware bounded retry policy")
    // Reflection gives a runnable, meaningful missing-policy RED before adding production code.
    val cls=type!!
    fun policy()=cls.getDeclaredConstructor().newInstance()
    fun begin(p: Any,now: Long)=cls.getMethod("begin",Long::class.javaPrimitiveType).invoke(p,now) as Long?
    fun result(p: Any,token: Long,granted: Boolean,now: Long)=cls.getMethod("result",Long::class.javaPrimitiveType,Boolean::class.javaPrimitiveType,Long::class.javaPrimitiveType).invoke(p,token,granted,now)
    fun change(p: Any,token: Long,change: String,now: Long)=cls.getMethod("change",Long::class.javaPrimitiveType,String::class.java,Long::class.javaPrimitiveType).invoke(p,token,change,now) as Boolean
    fun allowed(p: Any)=cls.getMethod("getAllowed").invoke(p) as Boolean
    fun ducked(p: Any)=cls.getMethod("getDucked").invoke(p) as Boolean
    val p=policy()
    val first=begin(p,100)!!
    result(p,first,true,100)
    expect(allowed(p),"initial grant permits playback")
    expect(change(p,first,"loss",200),"permanent loss requires audio/focus release")
    expect(!allowed(p),"permanent loss pauses output")
    expect(begin(p,5199) == null,"no focus reacquisition before five-second cooldown")
    expect(!change(p,first,"gain",5200) && !allowed(p),"abandoned request gain is stale")
    val second=begin(p,5200)!!
    expect(second != first,"retry owns a new request generation")
    result(p,second,true,5200)
    expect(allowed(p),"permanent-loss retry can restore output")
    expect(!change(p,first,"loss",5201) && allowed(p),"old loss cannot stop replacement")
    change(p,second,"transient",5300)
    expect(!allowed(p),"transient loss suspends playback")
    expect(begin(p,999999) == null,"transient loss never polls/re-requests focus")
    change(p,second,"gain",1000000)
    expect(allowed(p),"transient gain resumes same player")
    change(p,second,"duck",1000001)
    expect(ducked(p) && allowed(p),"duck does not abandon focus")
    change(p,second,"gain",1000002)
    expect(!ducked(p),"gain restores per-player level")
    change(p,second,"loss",1000100)
    val third=begin(p,1005100)!!
    result(p,third,false,1005100)
    expect(!allowed(p) && begin(p,1010099) == null,"failed request also backs off")
    expect(!change(p,third,"gain",1010100),"failed request late gain is invalid")
    val fourth=begin(p,1010100)!!
    result(p,fourth,true,1010100)
    change(p,fourth,"loss",1010200)
    expect(begin(p,Long.MAX_VALUE) == null,"at most four requests per ring, even repeated grant/loss")
    cls.getMethod("reset").invoke(p)
    expect(!change(p,fourth,"gain",1010201),"cleanup invalidates all prior callbacks")
    val fresh=begin(p,1010201)!!
    expect(fresh != fourth,"next ring resets budget but never reuses tokens")
    expect(begin(p,Long.MAX_VALUE) == null,"pending request cannot recursively request another")
    result(p,fourth,true,1010202)
    expect(!allowed(p),"stale synchronous result cannot grant a new ring")
    result(p,fresh,true,1010202)
    expect(allowed(p),"current synchronous result grants new ring")
    println("RING FOCUS MODEL: $assertions assertions passed")
    val fallbackType=runCatching { Class.forName("de.oxa.touchwiz.clock.RingFallback") }.getOrNull()
    expect(fallbackType != null,"queue-independent fallback needs a validated event-only policy")
    val fallback=fallbackType!!.getField("INSTANCE").get(null)
    val safe=fallbackType.getMethod("safe",RingEvent::class.java)
    val event=RingEvent("alarm:1:100000",1,100000,100000,spec=AlarmSpec(id=1,name="Private appointment",tone="content://private/tone",smartTone="content://private/smart"))
    val sanitized=safe.invoke(fallback,event) as RingEvent
    expect(sanitized.key == event.key && sanitized.kind == "alarm","fallback retains validated event identity")
    expect(sanitized.spec.name.isEmpty(),"fallback never exposes private names")
    expect(!sanitized.spec.tone.startsWith("content://") && !sanitized.spec.smartTone.startsWith("content://"),"fallback needs no private tone grants")
    expect(runCatching { safe.invoke(fallback,event.copy(phase="broken")) }.isFailure,"invalid metadata must not produce fallback")
    expect(runCatching { safe.invoke(fallback,event.copy(zone="bad/timezone")) }.isFailure,"invalid event timezone must not produce fallback")
    println("RING OUTPUT MODEL TOTAL: $assertions assertions passed")
    val privacyType=runCatching { Class.forName("de.oxa.touchwiz.clock.RingScreenPrivacy") }.getOrNull()
    expect(privacyType != null,"locked ring screens need an explicit name redaction policy")
    val privacy=privacyType!!.getField("INSTANCE").get(null)
    val label=privacyType.getMethod("label",String::class.java,Boolean::class.javaPrimitiveType,String::class.java)
    expect(label.invoke(privacy,"alarm",true,"Private appointment") == "Alarm","securely locked alarm never renders a personal name")
    expect(label.invoke(privacy,"alarm",false,"Private appointment") == "Private appointment","unlocked alarm can show chosen name")
    expect(label.invoke(privacy,"alarm",false,"") == "Alarm","unnamed alarm stays neutral")
    expect(label.invoke(privacy,"timer",true,"Private appointment") == "Zeit abgelaufen","locked timer remains actionable and neutral")
    expect(label.invoke(privacy,"test",true,"Private appointment") == "Testwecker","test ring label stays neutral")
    val contentType=runCatching { Class.forName("de.oxa.touchwiz.clock.RingScreenContent") }.getOrNull()
    expect(contentType!=null,"timer ring screen needs duration-based display rather than wall clock")
    val content=contentType!!.getField("INSTANCE").get(null)
    val timeText=contentType.getMethod("timeText",Boolean::class.javaPrimitiveType,String::class.java,java.lang.Long::class.java)
    expect(timeText.invoke(content,true,"12:34",5000L)=="00:00:05","timer alert displays scheduled five-second duration")
    expect(timeText.invoke(content,true,"12:34",3600000L)=="01:00:00","timer alert keeps hours")
    expect(timeText.invoke(content,false,"12:34",null)=="12:34","alarm ring still displays current wall time")
    expect(timeText.invoke(content,true,"12:34",null)=="—","unavailable timer duration is not fabricated")
    println("RING OUTPUT + CONTENT MODEL TOTAL: $assertions assertions passed")
}
