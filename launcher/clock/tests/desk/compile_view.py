#!/usr/bin/env python3
"""Compile the actual desk view and its real API dependencies, without Gradle."""
from pathlib import Path
import subprocess

clock = Path(__file__).resolve().parents[2]
repo = clock.parents[1]
cache = Path.home() / '.gradle/caches/modules-2/files-2.1'
def jar(group, artifact, version):
    return next((cache / group / artifact / version).glob('**/*.jar'))
stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.2.10')
annotations = jar('org.jetbrains', 'annotations', '13.0')
compiler = [jar('org.jetbrains.kotlin', a, '2.2.10') for a in ('kotlin-compiler-embeddable', 'kotlin-script-runtime')]
compiler += [stdlib, annotations, jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10'), jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.9.0')]
android = Path.home() / 'Android/Sdk/platforms/android-37.0/android.jar'
src = clock / 'src/main/java/de/oxa/touchwiz/clock'
names = ['DeskClockView.kt', 'DeskModel.kt', 'ClockTheme.kt', 'WeatherBridge.kt', 'AlarmSpec.kt', 'AlarmMath.kt', 'AlarmStore.kt', 'AlarmScheduler.kt', 'TimerController.kt', 'AlarmSettings.kt', 'AlarmReceiver.kt', 'ClockRingService.kt', 'ClockRingActivity.kt', 'ClockBriefing.kt']
missing = [n for n in names if not (src / n).exists()]
log_dir = repo / 'backup/deskchecks'
log_dir.mkdir(parents=True, exist_ok=True)
command = ['java', '-cp', ':'.join(map(str, compiler)), 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '17', '-classpath', ':'.join(map(str, [stdlib, annotations, android])), '-d', str(log_dir / 'desk-view.jar')] + [str(src / n) for n in names if n not in missing]
result = subprocess.run(command, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
text = ('Not-yet-written dependencies: ' + ', '.join(missing) + '\n' if missing else '') + '$ ' + ' '.join(command) + '\n' + result.stdout + '\nexit=' + str(result.returncode) + '\n'
(log_dir / 'view-compile.log').write_text(text)
print(text)
raise SystemExit(result.returncode or (1 if missing else 0))
