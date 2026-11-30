# Implementation contracts — S3 Clock

Package de.oxa.touchwiz.clock. Build from the repository root.
Parent owns Gradle/manifest, ClockTheme.kt, ClockActivity.kt (including alarm editor and stopwatch/timer UI), asset pipeline, launcher integration, final instrumentation and deployment.
Backend agent owns AlarmSpec.kt, AlarmMath.kt, AlarmStore.kt, AlarmScheduler.kt, AlarmReceiver.kt, RescheduleReceiver.kt, ClockRingService.kt, ClockRingActivity.kt, AlarmSettings.kt, TimerController.kt, StopwatchController.kt and its isolated model tests. World agent owns WorldClockView.kt, WorldStore.kt, WorldModel.kt and its isolated model tests. Desk agent owns DeskClockView.kt and its models/preferences/tests only. No agent edits another owner's files or operates devices, commits or builds the entire project while files are still being written.

## Backend API to implement exactly

data class AlarmSpec(id:Long=0, hour:Int=7, minute:Int=0, days:Int=0, weekly:Boolean=true, enabled:Boolean=true, name:String="", kind:String="sound", tone:String="clock_alarm", volume:Int=7, snoozeMinutes:Int=5, snoozeRepeats:Int=3, snoozeEnabled:Boolean=false, smartMinutes:Int=0, smartTone:String="clock_smart_fairy")

Kinds sound/vibrate/both/briefing. Weekday mask Monday=bit0 ... Sunday=bit6. days=0 means next occurrence once; weekly=false with selected weekdays consumes each chosen day once. Names max100 characters, alarms max10. Tone is generated raw resource name or persistently granted content URI. Volume uses the S Duos 0..7 scale. smartMinutes=0 disables prealarm; allowed values 0,3,5,10,15,30. Snooze minutes 3,5,10,15,30; repeats 1,2,3,5,10, or0 disables; snoozeEnabled controls whether the reminder is active.

AlarmStore(context).all():List<AlarmSpec>; .find(id:Long):AlarmSpec?; .save(spec:AlarmSpec):AlarmSpec assigns id when0; .delete(id:Long).
AlarmMath.next(spec:AlarmSpec, afterMillis:Long, zone:java.time.ZoneId):Long? (strictly future; DST handled with java.time).
AlarmScheduler.scheduleAll(context); .cancel(context,id:Long); .testAlarm(context,seconds:Int) creates an isolated audible test, not a normal persisted alarm and never consumes real alarms.
AlarmSettings(context) writable properties soundInSilent:Boolean=true; vibrateInSilent:Boolean=true; volumeAction:String="silence" (none/snooze/dismiss/silence). Alarms stay audible in silent/vibrate ringer mode unless the user disables "Ton im Lautlos-Modus".

TimerState(durationMs:Long, remainingMs:Long, running:Boolean) may have additional defaulted deadline/boot fields. TimerController(context): .read():TimerState, .remaining():Long, .start(durationMs:Long), .pause(), .resume(), .reset(). Use monotonic elapsed time in the same boot; wall deadline only for reboot recovery. Timer scheduling integrates into AlarmScheduler.scheduleAll and AlarmReceiver, emits kind timer to RingService. Never ring directly from a boot receiver.

StopwatchState(running:Boolean, laps:List<Long>) may add defaulted timing fields. StopwatchController(context): .read():StopwatchState, .elapsed():Long, .start(), .pause(), .lap():Boolean, .reset(). Laps are cumulative elapsed ms, limit999. Process death must not stop a running stopwatch; reboot policy must be explicit and tested.

Platform components named in parent manifest: AlarmReceiver, RescheduleReceiver, ClockRingService, ClockRingActivity. Receiver exported=false, explicit immutable PendingIntents; direct boot core in device-protected storage with private names in credential-protected storage. Own mediaPlayback FGS promotes before audio focus/audio. USAGE_ALARM, do not change global system stream volume or DND. Use per-player volume, bounded wake lock, complete cleanup. Notification high-priority alarm channel, content/fullscreen/dismiss/snooze intents, canUseFullScreenIntent fallback. No direct background startActivity. Ring UI should finish when dismissed; support alarm volume-key action; multiple simultaneous alarms must not silently overwrite/drop each other. Persist snooze due/count so unrelated scheduleAll calls cannot erase it. Rescheduling from a foreground launch must recover after Android force-stop, not promise force-stop-proof operation.

## Shared theme API parent supplies

object ClockTheme: dp(context, value:Int):Int; text(context,text:String,size:Float=18f,color:Int=Color.WHITE):TextView; button(context,text:String,action:()->Unit):Button; column(context):LinearLayout; row(context):LinearLayout; line(context):View; drawable(context,key:String):Drawable?; image(context,key:String):ImageView; font(context):Typeface.
Drawable keys are cp_ + original basename, generated privately. Backgrounds and digit images original firmware; original source res drawable-sw359dp-xhdpi-v13. Regular Roboto available as assets/Roboto-Regular.ttf. Child UI views may add their own private helpers; do not modify ClockTheme. UI strings German. Do not use network/services/sensors implicitly.

## World UI

WorldClockView(activity:Activity):LinearLayout. Parent mounts it below the 5-tab strip. Handle attach/detach ticker lifecycle. Child owns complete city list/add/search/delete/reorder/sort, automatic/off/+1h DST choices, list/map toggle and zoom. Max20 saved cities, persistent CP storage, day/night row imagery and original clock graphics. Generated asset world_cities.json has [{name,zone,lat,lon,country}], from host IANA zone1970.tab; coordinates must be real, not guessed from offsets. Use original world-map texture if available; inspect actual resources. No GPS permission; explain current-location control needs manual city selection rather than auto-requesting location.

## Desk UI

DeskClockView(activity:Activity):LinearLayout. Below parent tabs, can launch its own fullscreen Activity only if parent explicitly registers it (coordinate changes with parent); simplest local fullscreen toggle requests parent root views by tags clock_header and clock_tabs to hide/show them, restores on detach. Handle all ticker/saver lifecycle. Analog/digital clock, date, calendar toggle and optional permission-gated on-device event list (parent manifest READ_CALENDAR), next alarm from AlarmStore/AlarmMath, original day/night wallpaper, gallery image via ACTION_OPEN_DOCUMENT (parent ClockActivity dispatches onActivityResult to .onImageResult(data:Intent?)). Wallpaper preference default/home/gallery/album; home wallpaper on modern Android may be inaccessible: catch and explain, never pretend it worked. Per-window brightness only, not global WRITE_SETTINGS; keep-screen-on only while desk visible. Shortcuts via user-selected launcher apps, persist component ids; display/color/statusbar/settings controls. Weather can query only signature-protected content://de.oxa.touchwiz.launcher.weather/current cursor columns weather_json and weather_city; catch absent provider and do not show fabricated weather. No INTERNET permission. Calendar/mic/gallery access only after the user's explicit UI action. Samsung News, Samsung location alarm, power-on when phone is powered off and vendor docking hardware are nonportable; provide honest compatibility notes rather than dummy successful actions.

## Tests/build

Strict TDD: meaningful failing isolated Kotlin model test first, run it red, implement and run green. Prefer standalone model-test main functions if no JUnit cached. Gradle uses built-in Kotlin compiler jars under ~/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin. Parent can run final Android tests; no child device operations. Store your verification logs under backup/; only source/tests go in git. Return exact files, API deviations, model-test command/results and remaining limitations. Do not commit, overwrite another owner's files or stage all files.
