#!/usr/bin/env python3
"""Isolated Kotlin 2.2.10 desk models; no Gradle, devices, JUnit or downloads."""
from pathlib import Path
import subprocess
import sys

clock = Path(__file__).resolve().parents[2]
repo = clock.parents[1]
cache = Path.home() / '.gradle/caches/modules-2/files-2.1'
def jar(group, artifact, version):
    return next((cache / group / artifact / version).glob('**/*.jar'))
stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.2.10')
compiler = [jar('org.jetbrains.kotlin', a, '2.2.10') for a in ('kotlin-compiler-embeddable', 'kotlin-script-runtime')]
compiler += [stdlib, jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10'), jar('org.jetbrains', 'annotations', '13.0'), jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.9.0')]
label = sys.argv[1] if len(sys.argv) > 1 else 'green'
if not label.replace('-', '').replace('_', '').isalnum():
    raise SystemExit('simple log label required')
log_dir = repo / 'backup/deskchecks'
log_dir.mkdir(parents=True, exist_ok=True)
out = log_dir / (label + '.jar')
src = clock / 'src/main/java/de/oxa/touchwiz/clock/DeskModel.kt'
uri_mode = 'uri' in label
test = clock / 'src/modelTest/kotlin/de/oxa/touchwiz/clock/UriPermissionModelTest.kt' if uri_mode else Path(__file__).with_name('DeskReliabilityChecks.kt')
if uri_mode: src = clock / 'src/main/java/de/oxa/touchwiz/clock/UriPermissionModel.kt'
main = 'de.oxa.touchwiz.clock.UriPermissionModelTestKt' if uri_mode else 'de.oxa.touchwiz.clock.DeskReliabilityChecksKt'
command = ['java', '-cp', ':'.join(map(str, compiler)), 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '17', '-classpath', str(stdlib), '-d', str(out), str(src), str(test)]
transcript = []
for cmd in (command, ['java', '-cp', str(out) + ':' + str(stdlib), main]):
    transcript.append('$ ' + ' '.join(cmd))
    result = subprocess.run(cmd, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    transcript.append(result.stdout)
    transcript.append('exit=' + str(result.returncode))
    if result.returncode:
        break
text = '\n'.join(transcript) + '\n'
(log_dir / (label + '.log')).write_text(text)
print(text)
raise SystemExit(result.returncode)
