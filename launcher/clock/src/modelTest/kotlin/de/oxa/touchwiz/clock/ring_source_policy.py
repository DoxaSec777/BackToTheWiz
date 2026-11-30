#!/usr/bin/env python3
"""Source security/lifecycle checks, not Android runtime integration tests."""
from pathlib import Path
import sys,unittest,xml.etree.ElementTree as ET
ROOT=Path(__file__).resolve().parents[9]
SRC=ROOT/'launcher/clock/src/main/java/de/oxa/touchwiz/clock'
S=(SRC/'ClockRingService.kt').read_text()
A=(SRC/'ClockRingActivity.kt').read_text()

def body(text,name):
    start=text.index('fun '+name+'(')
    opening=text.index('{',start)
    depth=1
    for i in range(opening+1,len(text)):
        if text[i]=='{': depth+=1
        elif text[i]=='}': depth-=1
        if depth==0: return text[opening+1:i]
    raise AssertionError('unterminated '+name)

class FocusAdapter(unittest.TestCase):
    def test_alarm_audio_policy_is_preserved(self):
        self.assertIn('AudioAttributes.USAGE_ALARM',S)
        self.assertIn('p.setVolume(volume,volume)',S)
        for forbidden in ('setStreamVolume','setRingerMode','adjustStreamVolume','setInterruptionFilter'):
            self.assertNotIn(forbidden,S)
        settings=(SRC/'AlarmSettings.kt').read_text()
        self.assertIn('bool("soundInSilent",AlarmDefaults.SOUND_IN_SILENT)',settings)
        self.assertIn('bool("vibrateInSilent",AlarmDefaults.VIBRATE_IN_SILENT)',settings)
        defaults=(SRC/'AlarmMath.kt').read_text()
        self.assertIn('const val SOUND_IN_SILENT = true',defaults)
        self.assertIn('const val VIBRATE_IN_SILENT = true',defaults)
    def test_permanent_loss_releases_audio_and_uses_policy(self):
        begin=body(S,'beginOutput')
        self.assertIn('focusRetry.begin(',begin)
        self.assertIn('focusRetry.change(',begin)
        self.assertIn('releaseAudio()',begin)
        self.assertIn('AUDIOFOCUS_LOSS_TRANSIENT -> "transient"',begin)
        self.assertIn('AUDIOFOCUS_LOSS -> "loss"',begin)
        self.assertNotIn('player == null',body(S,'applyOutput'))
        self.assertIn('focusRetry.reset()',body(S,'cleanupOutput'))
        self.assertIn('generation++',body(S,'releaseAudio'))
        self.assertIn('focus=null',body(S,'releaseAudio'))
        self.assertIn('player=null',body(S,'releaseAudio'))

class BroadcastPolicy(unittest.TestCase):
    def test_signature_permission_declared_and_held(self):
        manifest=ET.parse(ROOT/'launcher/clock/src/main/AndroidManifest.xml').getroot()
        name='{http://schemas.android.com/apk/res/android}name'
        protection='{http://schemas.android.com/apk/res/android}protectionLevel'
        permission='de.oxa.touchwiz.clock.permission.INTERNAL_CHANGED'
        self.assertTrue(any(p.get(name)==permission and p.get(protection)=='signature' for p in manifest.findall('permission')))
        self.assertTrue(any(p.get(name)==permission for p in manifest.findall('uses-permission')))
    def test_both_receiver_branches_require_permission(self):
        for text in (S,A):
            registrations=[line for line in text.splitlines() if 'registerReceiver(changes,' in line]
            self.assertEqual(2,len(registrations))
            for line in registrations:
                self.assertIn('INTERNAL_CHANGED_PERMISSION,handler',line)
            self.assertIn('Context.RECEIVER_NOT_EXPORTED',registrations[0])
        scheduler=(SRC/'AlarmScheduler.kt').read_text()
        self.assertIn('sendBroadcast(Intent(ClockRingService.CHANGED).setPackage(context.packageName))',scheduler)

class ForegroundPolicy(unittest.TestCase):
    def test_minimal_promotion_precedes_queue_and_rich_notification(self):
        start=body(S,'onStartCommand')
        self.assertIn('promoteMinimal()',start,'minimal promotion must exist before ring queue parsing')
        self.assertLess(start.index('promoteMinimal()'),start.index('ClockCore.rings(this)'))
        self.assertLess(start.index('promoteMinimal()'),start.index('notification(this,'))
        minimal=body(S,'promoteMinimal')
        self.assertIn('STARTING_NOTIFICATION',minimal)
        self.assertIn('minimalNotification(this)',minimal)
        self.assertNotIn('ClockCore',minimal)
        self.assertNotIn('channels(this)',body(S,'onCreate'))
    def test_minimal_notification_has_no_metadata_or_fullscreen_side_effect(self):
        self.assertIn('fun minimalNotification(',S,'metadata-independent notification missing')
        minimal=body(S,'minimalNotification')
        self.assertIn('android.R.drawable.ic_lock_idle_alarm',minimal)
        for unsafe in ('ClockCore','AlarmStore','RingMath','setFullScreenIntent','activity('):
            self.assertNotIn(unsafe,minimal)
        self.assertIn('cancel(STARTING_NOTIFICATION)',S)
    def test_fallback_does_not_parse_queue_or_private_state(self):
        fallback=body(S,'postFallback')
        self.assertIn('RingFallback.safe(event)',fallback)
        self.assertNotIn('ClockCore',fallback)
        self.assertNotIn('AlarmStore',fallback)
        self.assertIn('notification(context,validated,1,FALLBACK_CHANNEL)',fallback)
    def test_refresh_corruption_is_caught_after_promotion(self):
        self.assertIn('refresh(); if (promoted) handler.postDelayed(this,500)',S)
        refresh=body(S,'refresh')
        self.assertIn('try',refresh)
        self.assertIn('catch (e: RuntimeException)',refresh)
        self.assertIn('stopRinging()',refresh)

class LockscreenPolicy(unittest.TestCase):
    def test_private_label_is_explicitly_redacted_and_lifecycle_cleared(self):
        self.assertIn('RingScreenPrivacy.label(current.kind,locked,detail.name)',A)
        self.assertIn('getOrDefault(true)',A)
        self.assertIn('rendered=""',body(A,'onStop'))
        self.assertIn('root.removeAllViews()',body(A,'onStop'))
        self.assertIn('render()',body(A,'onStart'))
        self.assertIn('render()',body(A,'onWindowFocusChanged'))
    def test_secure_keyguard_is_not_dismissed_and_screen_wake_is_retained(self):
        for forbidden in ('requestDismissKeyguard','FLAG_DISMISS_KEYGUARD','disableKeyguard','startActivity('):
            self.assertNotIn(forbidden,A)
        self.assertIn('setShowWhenLocked(true);setTurnScreenOn(true)',A)
        self.assertIn('FLAG_SHOW_WHEN_LOCKED',A)
        self.assertIn('FLAG_TURN_SCREEN_ON',A)
        self.assertIn('WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()',A)
        self.assertIn('setFullScreenIntent(content,true)',S)
        self.assertIn('manager.canUseFullScreenIntent()',S)
    def test_corrupt_queue_cannot_crash_ui_or_volume_keys(self):
        self.assertIn('showDataError(e)',body(A,'render'))
        self.assertIn('runCatching { ClockCore.rings(this) }',body(A,'onKeyDown'))
        self.assertIn('Schließen',body(A,'showDataError'))

if __name__=='__main__': unittest.main()
