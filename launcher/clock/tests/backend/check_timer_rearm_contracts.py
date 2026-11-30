#!/usr/bin/env python3
"""Source integration guards for the consumed-RTC/early-monotonic timer regression.

These deliberately do not claim platform/runtime coverage: TimerRearmAdapterChecks
exercises that seam with an actual clock jump and AlarmManager on the emulator.
"""
from pathlib import Path
import unittest
from check_backend_contracts import method

SRC = Path(__file__).resolve().parents[2] / 'src/main/java/de/oxa/touchwiz/clock'


def source(name):
    return (SRC / (name + '.kt')).read_text()


class TimerRearmContracts(unittest.TestCase):
    def test_rejected_delivery_rearms_without_entering_fallback_or_global_plan(self):
        body = method(source('AlarmReceiver'), 'deliver')
        rejection = body[body.index('if (!ClockCore.deliver(context,e,scheduled))'):]
        self.assertIn('AlarmScheduler.rearmEarlyTimer(context,e)', rejection,
                      'Consumed RTC wakeup is dropped on early monotonic rejection')
        branch = method('fun rejection() ' + rejection[rejection.index('{'):], 'rejection')
        self.assertIn('runCatching { AlarmScheduler.rearmEarlyTimer(context,e) }', branch,
                      'Rearm failure must not escape into immediate fallback playback')
        self.assertIn('return@synchronized', branch)
        for forbidden in ['scheduleAll(', 'postFallback(', 'startForegroundService(', 'ClockCore.events(context,']:
            self.assertNotIn(forbidden, branch)

    def test_rearm_arms_only_existing_identity_without_decoding_queue_or_writing(self):
        text = source('AlarmScheduler')
        self.assertIn('fun rearmEarlyTimer(', text, 'Missing targeted platform-wakeup repair')
        body = method(text, 'rearmEarlyTimer')
        self.assertIn('synchronized(ClockCore.lock)', text[text.index('fun rearmEarlyTimer('):text.index('fun rearmEarlyTimer(')+180])
        self.assertIn('TimerController(context).earlyWakeupAt(event) ?: return@synchronized', body)
        self.assertIn('setAlarmClock(', body)
        self.assertIn('pending(context,event,PendingIntent.FLAG_UPDATE_CURRENT)', body,
                      'Must retain the consumed PendingIntent eventKey, not invent a new stored event')
        for forbidden in ['replace(', 'scheduleAll(', 'cancel(', 'ClockCore.', '.edit(', 'commit(', 'rings(', 'events(', 'prepareBoot(']:
            self.assertNotIn(forbidden, body, 'Repair must not touch global scheduling or raw durable state')

    def test_target_requires_current_running_identity_and_future_monotonic_wakeup(self):
        text = source('TimerController')
        self.assertIn('fun earlyWakeupAt(', text, 'Missing non-writing timer-specific eligibility check')
        body = method(text, 'earlyWakeupAt')
        for required in ['event.kind != "timer"', 'TimerMath.recover(load()', '!s.running',
                         'event.key != "timer:${s.bootCount}:${s.deadlineElapsedMs}"',
                         'now+maxOf(s.remainingMs,250L)']:
            self.assertIn(required, body)
        for forbidden in ['read()', 'save(', 'commit(', '.edit(', 'scheduledEvent(', 'rings(', 'events(']:
            self.assertNotIn(forbidden, body, 'Early/stale rejection must be non-writing and queue independent')
        claim = method(text, 'prepareClaim')
        self.assertIn('s.remainingMs > 0', claim)
        self.assertIn('event.key', claim)
        for forbidden in ['read()', 'save(', 'commit(', 'rearm']:
            self.assertNotIn(forbidden, claim, 'Atomic delivery/rollback must remain unchanged')

    def test_deadline_crossing_between_rejection_and_rearm_keeps_a_future_wakeup(self):
        body = method(source('TimerController'), 'earlyWakeupAt')
        self.assertNotIn('s.remainingMs <= 0', body,
                         'An early claim can expire before the repair read; dropping it loses the last wakeup')
        self.assertIn('now+maxOf(s.remainingMs,250L)', body,
                      'A matching still-running timer needs a future wakeup even at the expiry boundary')


if __name__ == '__main__':
    unittest.main(verbosity=2)
