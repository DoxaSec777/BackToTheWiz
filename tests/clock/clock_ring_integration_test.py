#!/usr/bin/env python3
"""Contracts at the production adapters joining independently owned ring policies."""
from pathlib import Path
import unittest
ROOT=Path(__file__).resolve().parents[2]
BASE=ROOT/'launcher/clock/src/main/java/de/oxa/touchwiz/clock'

class RingIntegration(unittest.TestCase):
    def test_explicit_dismiss_is_forwarded_to_revision_checked_store(self):
        source=(BASE/'ClockRingService.kt').read_text()
        self.assertIn('stop(target,action == SNOOZE,explicitDismiss = action == DISMISS)',source)
    def test_smart_snooze_affordance_uses_policy_not_postponed_event(self):
        for name in ('ClockRingActivity.kt','ClockRingService.kt'):
            source=(BASE/name).read_text()
            self.assertNotIn('RingMath.snoozed(',source,name)
            self.assertIn('RingMath.canSnooze(',source,name)
    def test_timer_alert_reads_duration_and_uses_separate_display_policy(self):
        source=(BASE/'ClockRingActivity.kt').read_text()
        self.assertIn('TimerController(this).read().durationMs',source)
        self.assertIn('RingScreenContent.timeText(',source)
        self.assertIn('Timerdauer nicht verfügbar',source)

if __name__=='__main__':unittest.main(verbosity=2)
