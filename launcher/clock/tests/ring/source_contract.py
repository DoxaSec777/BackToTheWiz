#!/usr/bin/env python3
"""Narrow source regression; NOT a substitute for FallbackAdapterChecks on Android.

Run: python3 launcher/clock/tests/ring/source_contract.py
The pre-fix command reads rings unguarded, so the first test is genuinely RED.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[4]
SOURCE = ROOT / 'launcher/clock/src/main/java/de/oxa/touchwiz/clock/ClockRingService.kt'
TEXT = SOURCE.read_text()


def block(text, marker):
    start = text.index('{', text.index(marker))
    depth = 1
    for end in range(start + 1, len(text)):
        depth += (text[end] == '{') - (text[end] == '}')
        if not depth:
            return text[start + 1:end]
    raise AssertionError('Unterminated block: ' + marker)


def code(text):
    return re.sub(r'\s+', '', re.sub(r'//[^\n]*', '', text))


class ExactFallbackDismissal(unittest.TestCase):
    def test_corrupt_queue_has_narrow_read_only_exact_dismiss_escape(self):
        command = block(TEXT, 'fun command(')
        # Catch only the failing read, not stop/commit/reschedule failures.
        self.assertIn('valqueue=try{ClockCore.rings(context)}catch(e:ClockDataException){', code(command),
                      'corrupt rings prevent Beenden from reaching exact fallback cancellation')
        recovery = block(command, 'catch (e: ClockDataException)')
        # Deliberately pin this security-critical branch: no state writes, broad cancellation,
        # reschedule/changed broadcast, or successful snooze/silence recovery is allowed.
        self.assertEqual('if(action==DISMISS&&key!=null){clearFallback(context,key);return}throwe', code(recovery))

    def test_exact_notification_tag_and_id_are_preserved(self):
        self.assertIn('private const val FALLBACK_NOTIFICATION=533344', TEXT)
        clear = block(TEXT, 'fun clearFallback(')
        self.assertEqual('context.getSystemService(NotificationManager::class.java).cancel(key,FALLBACK_NOTIFICATION)', code(clear))
        self.assertNotIn('cancelAll(', TEXT)

    def test_normal_dismiss_still_persists_before_cancelling_fallback(self):
        command = block(TEXT, 'fun command(')
        normal = command[command.index('val target='):]
        self.assertIn('explicitDismiss = action == DISMISS', normal)
        self.assertLess(normal.index('AlarmStore(context).stop('), normal.index('clearFallback(context,target.key)'))
        self.assertIn('ClockCore.rings(context,queue.map', normal)
        self.assertIn('AlarmScheduler.changed(context)', command)

    def test_unknown_action_guard_precedes_any_queue_read(self):
        command = block(TEXT, 'fun command(')
        self.assertLess(command.index('require(action in setOf(DISMISS,SNOOZE,SILENCE))'), command.index('ClockCore.rings(context)'))

    def test_real_notification_action_remains_private_immutable_and_exact(self):
        self.assertIn('Intent(context,AlarmReceiver::class.java).setAction(action)', TEXT)
        self.assertIn('.putExtra("key",e.key)', TEXT)
        self.assertIn('PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE', TEXT)
        self.assertIn('"Beenden",action(context,e,DISMISS)', TEXT)
        fallback = block(TEXT, 'fun postFallback(')
        self.assertIn('RingFallback.safe(event)', fallback)
        self.assertIn('.notify(validated.key,FALLBACK_NOTIFICATION,', fallback)
        self.assertNotIn('ClockCore', fallback)


if __name__ == '__main__':
    unittest.main(verbosity=2)
