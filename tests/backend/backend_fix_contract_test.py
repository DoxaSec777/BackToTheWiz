"""Source-level regression checks for the Android-only backend seams.

These checks complement the isolated Kotlin model test. They deliberately avoid
Gradle, Android devices, and runtime framework fakes while guarding the
fail-closed persistence and service-promotion paths that need Android classes.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CLOCK = ROOT / "launcher/clock/src/main/java/de/oxa/touchwiz/clock"


def require(text: str, needle: str, label: str) -> None:
    if needle not in text:
        raise AssertionError(f"{label}: missing {needle!r}")


def test_corrupt_persistence_fails_closed() -> None:
    store = (CLOCK / "AlarmStore.kt").read_text()
    require(store, "internal class ClockDataException", "corruption error type")
    require(store, "throw ClockDataException(\"Beschädigte Uhrdaten\"", "malformed JSON rejection")
    require(store, "fun <T> list(context: Context,key: String", "strict list decoder")
    require(store, "list(context,\"events\")", "event decoder")
    require(store, "list(context,\"rings\")", "ring decoder")
    require(store, "ClockCore.list(context,\"alarms\")", "alarm decoder")
    require(store, "reportDataError(context,key", "persisted data error")
    if "mapNotNull" in store or "getOrDefault(core)" in store:
        raise AssertionError("corrupt persisted entries must not be silently dropped")


def test_service_promotion_has_a_service_side_fallback() -> None:
    service = (CLOCK / "ClockRingService.kt").read_text()
    start = service.index("override fun onStartCommand")
    body = service[start:service.index("private fun finish", start)]
    require(body, "catch (e: RuntimeException)", "startForeground exception handling")
    require(body, "postFallback(this,it)", "service-side fallback notification")
    require(service, "fun postFallback(context: Context,event: RingEvent)", "fallback helper")
    require(service, "catch (e: RuntimeException)", "fallback failure containment")


def test_delivery_validation_and_revision_close_the_save_cancel_gap() -> None:
    math = (CLOCK / "AlarmMath.kt").read_text()
    receiver = (CLOCK / "AlarmReceiver.kt").read_text()
    store = (CLOCK / "AlarmStore.kt").read_text()
    scheduler = (CLOCK / "AlarmScheduler.kt").read_text()
    require(math, "fun acceptsDelivery", "delivery validator")
    require(math, "current.revision == event.revision", "revision comparison")
    require(receiver, "AlarmMath.acceptsDelivery(e,current)", "receiver validation")
    require(store, "AlarmMath.revise(all,spec", "revisioned save")
    save_body = store[store.index("fun save"):store.index("fun delete")]
    require(save_body, "AlarmScheduler.cancel(context,id)", "save/cancel critical section")
    require(scheduler, "AlarmStore(context).coreAll()", "direct-boot scheduler core")


def test_smart_delivery_retains_the_main_occurrence() -> None:
    math = (CLOCK / "AlarmMath.kt").read_text()
    receiver = (CLOCK / "AlarmReceiver.kt").read_text()
    require(math, "fun afterDelivery(event: RingEvent", "smart/main delivery retention helper")
    require(math, "it.phase == \"main\" || it.phase == \"snooze\"", "main event retention during planning")
    require(receiver, "ClockCore.events(context,AlarmMath.afterDelivery(e,scheduled))", "delivery event retention")
    require(receiver, '"smart","snooze" -> Unit', "smart/snooze delivery defers consumption")
    if '"smart" -> { ClockCore.suppress' in receiver:
        raise AssertionError("smart delivery must not suppress the main occurrence")


def test_strict_state_and_event_validation_preserves_corrupt_raw_data() -> None:
    spec = (CLOCK / "AlarmSpec.kt").read_text()
    store = (CLOCK / "AlarmStore.kt").read_text()
    timer = (CLOCK / "TimerController.kt").read_text()
    stopwatch = (CLOCK / "StopwatchController.kt").read_text()
    require(spec, "fun checked(): TimerState", "timer schema validation")
    require(spec, "fun checked(): StopwatchState", "stopwatch schema validation")
    require(spec, "fun checked(): RingEvent", "ring schema validation")
    require(store, "requiredLong(j,\"id\")", "strict alarm field type validation")
    require(store, "requiredBoolean(j,\"silenced\")", "strict ring field type validation")
    require(store, "reportDataError(context,key", "durable list data error")
    require(timer, "reportDataError(context,\"timer\"", "durable timer data error")
    require(stopwatch, "reportDataError(context,\"stopwatch\"", "durable stopwatch data error")
    if "getOrDefault(TimerState" in timer or "getOrDefault(StopwatchState" in stopwatch:
        raise AssertionError("corrupt timer/stopwatch state must not default")
    if 'remove("alarms")' in store or 'remove("events")' in store or 'remove("rings")' in store:
        raise AssertionError("corrupt raw records must be preserved")


def test_fallback_notification_uses_validated_direct_boot_event_only() -> None:
    math = (CLOCK / "AlarmMath.kt").read_text()
    service = (CLOCK / "ClockRingService.kt").read_text()
    require(math, "fun notificationContent(event: RingEvent", "pure fallback content")
    require(service, "RingMath.notificationContent(it,count)", "fallback notification direct-boot content")
    notification = service[service.index("private fun notification"):service.index("fun postFallback", service.index("private fun notification"))]
    if "AlarmStore(context).details" in notification:
        raise AssertionError("fallback notification must not read credential-protected details")


if __name__ == "__main__":
    tests = [
        test_corrupt_persistence_fails_closed,
        test_service_promotion_has_a_service_side_fallback,
        test_delivery_validation_and_revision_close_the_save_cancel_gap,
        test_smart_delivery_retains_the_main_occurrence,
        test_strict_state_and_event_validation_preserves_corrupt_raw_data,
        test_fallback_notification_uses_validated_direct_boot_event_only,
    ]
    for test in tests:
        test()
        print(f"PASS {test.__name__}")
    print(f"BACKEND CONTRACT TESTS: {len(tests)} passed")

