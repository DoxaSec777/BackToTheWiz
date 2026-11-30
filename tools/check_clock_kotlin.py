#!/usr/bin/env python3
"""Run isolated real Kotlin/JVM model tests using the installed Gradle compiler cache."""
import argparse
import os
from pathlib import Path
import re
import subprocess

p=argparse.ArgumentParser()
p.add_argument('--main',required=True)
p.add_argument('--android',action='store_true',help='Include the installed public SDK for API compilation checks')
p.add_argument('sources',nargs='+')
a=p.parse_args()
if not re.fullmatch(r'[A-Za-z_][\w.$]*',a.main):
    p.error('invalid main class')
root=Path(__file__).resolve().parents[1]
cache=Path.home()/'.gradle/caches/modules-2/files-2.1'
compiler=list((cache/'org.jetbrains.kotlin/kotlin-compiler-embeddable').glob('*/*/*.jar'))
if not compiler:
    raise SystemExit('Build the Android project once to populate Kotlin compiler cache')
version=sorted(compiler,key=lambda x:x.stat().st_mtime)[-1].parents[1].name
jars=[]
for group in ('org.jetbrains.kotlin','org.jetbrains.kotlinx','org.jetbrains.intellij.deps','org.jetbrains'):
    group_root=cache/group
    if group_root.exists():
        jars.extend(group_root.glob('*/*/*/*.jar'))
jars=sorted(jars,key=lambda x:(version not in x.parts,str(x)))
cp=os.pathsep.join(str(j) for j in jars)
model_jars=[j for j in jars if (j.parents[2].name=='kotlin-stdlib' and j.parents[1].name==version) or j.parents[2].name=='annotations']
if a.android:
    sdk=Path(os.environ.get('ANDROID_HOME',str(Path.home()/'Android/Sdk')))/'platforms/android-37.0/android.jar'
    if not sdk.is_file(): raise SystemExit('Public API37 SDK is not installed')
    model_jars.append(sdk)
model_cp=os.pathsep.join(str(j) for j in model_jars)
source=[str(Path(s).resolve(strict=True)) for s in a.sources]
out=root/'backup/model-tests'/a.main
out.mkdir(parents=True,exist_ok=True)
jar=out/'model.jar'
java=Path('/usr/lib/jvm/java-21-openjdk-amd64/bin/java')
subprocess.run([str(java),'-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-jvm-target','17','-classpath',model_cp,'-d',str(jar),*source],check=True)
subprocess.run([str(java),'-cp',str(jar)+os.pathsep+model_cp,a.main],check=True)
