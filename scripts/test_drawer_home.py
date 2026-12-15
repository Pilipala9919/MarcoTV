# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Run drawer and default-home UI checks without changing HOME preferences."""
import argparse,subprocess,zipfile,os
from pathlib import Path
from build import ROOT,JDK,TOOLS,env,executable,run
from build import ANDROID as SDK14
def main():
 p=argparse.ArgumentParser();p.add_argument('--adb',default='adb');p.add_argument('--serial');p.add_argument('--compile-only',action='store_true');p.add_argument('--screenshot',type=Path);a=p.parse_args()
 if not a.compile_only and not a.serial:p.error('--serial is required unless --compile-only is set')

 adb=[a.adb,'-s',a.serial]
 def call(*args):
  args=list(args)
  if args[0]=='shell':args.insert(1,'-x')
  if args[0]=='install':args.insert(1,'--no-streaming')
  return subprocess.check_output(adb+args,timeout=180).decode('utf8',errors='replace')
 if not a.compile_only:
  if int(call('shell','getprop','ro.build.version.sdk').strip())<23:raise RuntimeError('Requires API 23+')
  if 'mWakefulness=Awake' not in call('shell','dumpsys','power'):raise RuntimeError('TV is not awake; no UI test started.')
  if 'mFinished=false' in call('shell','dumpsys','activity'):raise RuntimeError('Another instrumentation is running; shared TV left untouched.')
 f=ROOT/'build/drawer-home-tests'
 for folder in ['classes','dex']:(f/folder).mkdir(parents=True,exist_ok=True)
 (f/'manifest.xml').write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.pilipala.tvhome.drawer.tests"><uses-sdk android:minSdkVersion="23" android:targetSdkVersion="28"/><application/><instrumentation android:name="com.pilipala.tvhome.DrawerHomeChecks" android:targetPackage="com.pilipala.tvhome"/></manifest>',encoding='utf8')
 run(executable(TOOLS,'aapt2'),'link','-o',f/'res.apk','--manifest',f/'manifest.xml','-I',SDK14)
 run(executable(JDK/'bin','javac'),'-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-classpath',str(SDK14)+os.pathsep+str(ROOT/'build/classes.jar'),'-d',f/'classes',ROOT/'scripts/DrawerHomeChecks.java')
 with zipfile.ZipFile(f/'classes.jar','w') as z:
  for file in (f/'classes').rglob('*.class'):z.write(file,file.relative_to(f/'classes').as_posix())
 run(executable(JDK/'bin','java'),'-cp',TOOLS/'lib/d8.jar','com.android.tools.r8.D8','--min-api','23','--lib',SDK14,'--classpath',ROOT/'build/classes.jar','--output',f/'dex',f/'classes.jar')
 with zipfile.ZipFile(f/'res.apk') as z,zipfile.ZipFile(f/'unsigned.apk','w') as out:
  for item in z.infolist():out.writestr(item,z.read(item.filename))
  out.write(f/'dex/classes.dex','classes.dex')
 run(executable(TOOLS,'zipalign'),'-f','4',f/'unsigned.apk',f/'aligned.apk');env.setdefault('MARCOTV_STORE_PASSWORD','android')
 run(executable(JDK/'bin','java'),'-jar',TOOLS/'lib/apksigner.jar','sign','--min-sdk-version','23','--ks',os.environ.get('MARCOTV_KEYSTORE',str(ROOT/'private/development.p12')),'--ks-key-alias',os.environ.get('MARCOTV_KEY_ALIAS','tvhome'),'--ks-pass','env:MARCOTV_STORE_PASSWORD','--out',f/'tests.apk',f/'aligned.apk')
 if a.compile_only:
  print('Drawer/home test APK compiled; no device connected or changed.');return
 print(call('install','-r',str(f/'tests.apk')),flush=True)
 try:
  result=call('shell','am','instrument','-w','-e','screenshot',str(bool(a.screenshot)).lower(),'com.pilipala.tvhome.drawer.tests/com.pilipala.tvhome.DrawerHomeChecks');(f/'result.txt').write_text(result,encoding='utf8');print(result)
  if ' drawer/home checks' not in result or 'OK ' not in result or 'FAIL' in result:raise RuntimeError('Drawer device checks failed')
  if a.screenshot:
   remote='/sdcard/Android/data/com.pilipala.tvhome/files/drawer-check.png'
   call('pull',remote,str(a.screenshot))
   call('shell','rm','-f',remote)
 finally:print(call('uninstall','com.pilipala.tvhome.drawer.tests'))
if __name__=='__main__':main()
