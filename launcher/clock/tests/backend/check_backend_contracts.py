#!/usr/bin/env python3
"""Narrow source integration guards, not Android runtime tests."""
from pathlib import Path
import re
import unittest

SRC = Path(__file__).resolve().parents[2] / 'src/main/java/de/oxa/touchwiz/clock'

def source(name):
    return (SRC / (name + '.kt')).read_text()

def method(text, name):
    start = text.index('fun ' + name + '(')
    brace = text.index('{', start)
    depth = 1
    end = brace + 1
    while depth:
        depth += (text[end] == '{') - (text[end] == '}')
        end += 1
    return text[brace:end]

class BackendContracts(unittest.TestCase):
    def test_validated_metadata_reads(self):
        store = source('AlarmStore')
        self.assertNotIn('getInt("rescheduled_boot"', store)
        self.assertNotIn('getLong("next_id"', store)
        for name, typ, key in [('rescheduledBoot', 'Int', 'rescheduled_boot'), ('nextId', 'Long', 'next_id')]:
            body = method(store, name)
            self.assertIn('as? ' + typ, body)
            self.assertIn('reportDataError(context,"' + key + '"', body)
            self.assertIn('throw', body)
        save = method(store, 'save')
        self.assertIn('ClockCore.nextId(context,all)', save)
        self.assertIn('Math.addExact', save)
        self.assertRegex(save, r'require\(spec.id == 0L \|\| all.any')
        self.assertNotIn('id+1', save)

    def test_delivery_is_one_transaction_and_known_event_survives_corrupt_rings(self):
        store = source('AlarmStore')
        receiver = source('AlarmReceiver')
        self.assertIn('fun deliver(', store, 'delivery must have one store transaction')
        body = method(store, 'deliver')
        for key in ['events', 'rings', 'suppressed']:
            self.assertIn('putString' + ('Set' if key == 'suppressed' else '') + '("' + key + '"', body)
        self.assertEqual(1, body.count('commitDelivery('))
        self.assertNotIn('commit(', body)
        self.assertLess(body.index('rings(context)'), body.index('commitDelivery('))
        self.assertLess(body.index('suppressed(context)'), body.index('commitDelivery('))
        commit = method(store, 'commitDelivery')
        self.assertIn('restoreDelivery', commit)
        self.assertIn('reportDataError(context,"delivery"', commit)
        delivery = method(receiver, 'deliver')
        self.assertNotIn('ClockCore.prepareBoot(', delivery)
        self.assertIn('ClockCore.deliver(context,e,scheduled)', delivery)
        self.assertLess(delivery.index('val ring='), delivery.index('ClockCore.deliver('))
        self.assertIn('ClockRingService.postFallback(context,ring)', delivery)
        self.assertNotIn('ClockCore.suppress(', delivery)
        self.assertNotIn('ClockCore.rings(context,', delivery)
        self.assertIn('runCatching { AlarmScheduler.scheduleAll(context) }', delivery)
        self.assertLess(delivery.index('runCatching { AlarmScheduler.scheduleAll'), delivery.index('context.startForegroundService'))

    def test_timer_claim_belongs_to_durable_delivery_not_receiver(self):
        receiver = method(source('AlarmReceiver'), 'deliver')
        self.assertNotIn('.claim()', receiver, 'receiver currently stops timer before delivery validation/commit')
        store = source('AlarmStore')
        delivery = method(store, 'deliver')
        self.assertIn('prepareClaim(event)', delivery)
        self.assertIn('putString("timer"', delivery)
        self.assertIn('event.kind == "timer"', delivery)
        self.assertLess(delivery.index('prepareClaim(event)'), delivery.index('commitDelivery('))
        restore = method(store, 'restoreDelivery')
        self.assertIn('before.keys', restore, 'rollback must include the exact conditional timer snapshot')
        prepare = method(source('TimerController'), 'prepareClaim')
        self.assertNotIn('read()', prepare, 'read may commit boot recovery before delivery')
        self.assertNotIn('save(', prepare)
        self.assertNotIn('commit(', prepare)
        self.assertIn('event.key', prepare, 'stale timer identity must be rejected')
        self.assertRegex(prepare, r'remainingMs\s*>\s*0', 'early timers must not be consumed')

    def test_wall_clock_rebuild_filters_before_arming(self):
        receiver=source('RescheduleReceiver')
        self.assertNotIn('AlarmScheduler.replace(', receiver, 'time-change path must not temporarily arm unfiltered snoozes')
        self.assertIn('AlarmScheduler.scheduleAll(context,wallChanged)', receiver)
        scheduler=source('AlarmScheduler')
        self.assertIn('rebuildWallClock', scheduler)
        self.assertIn('if (rebuildWallClock) old.filterNot', scheduler)

    def test_stop_uses_effective_dismissal(self):
        stop = method(source('AlarmStore'), 'stop')
        self.assertIn('transition.dismissed', stop)
        self.assertNotIn('&& !snooze', stop)
        self.assertIn('transition.suppressedKey == event.key && AlarmMath.acceptsDelivery(event,current)', stop)
        self.assertIn('AlarmMath.canStopConsume(event,current,explicitDismiss)', stop)

    def test_smart_snooze_is_prealert_only_and_explicit_dismiss_is_distinct(self):
        math=source('AlarmMath')
        stop=method(math,'stop')
        self.assertIn('if (snooze && target.phase == "smart")', stop)
        self.assertIn('scheduled.filterNot{it.eventKey==target.eventKey}', stop.replace(' ', ''))
        self.assertIn('explicitDismiss', stop)
        self.assertIn('target.phase == "smart"', stop)
        self.assertIn('fun canSnooze(event: RingEvent', math)
        self.assertIn('event.phase == "smart"', math[math.index('fun canSnooze'):])
        self.assertIn('event.phase == "smart" || expired(event,now)', math)

if __name__ == '__main__':
    unittest.main(verbosity=2)
