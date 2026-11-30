#!/usr/bin/env python3
"""Source contracts derived from the original S Duos checkbox/color selectors."""
from pathlib import Path
import unittest
R=Path(__file__).resolve().parents[2]
B=R/'launcher/clock/src/main/java/de/oxa/touchwiz/clock'
class WidgetReference(unittest.TestCase):
    def test_original_disabled_checkbox_assets_are_generated(self):
        source=(R/'tools/clock_assets.py').read_text()
        for state in ('on','off'):
            self.assertIn("'tw_btn_check_"+state+"_disabled_holo_dark'",source)
    def test_checkbox_uses_actual_disabled_state_not_faded_checked_glyph(self):
        source=(B/'S3Widgets.kt').read_text().split('class TwCheck(',1)[1].split('class S3NumberPicker(',1)[0]
        self.assertIn('"_disabled"',source)
        self.assertNotIn('else .4f',source)
    def test_unpressed_weekly_label_matches_effective_original_selector(self):
        source=(B/'ClockActivity.kt').read_text()
        self.assertIn('weekLabel.setTextColor(0xFF6B6B6B.toInt())',source)
if __name__=='__main__':unittest.main(verbosity=2)
