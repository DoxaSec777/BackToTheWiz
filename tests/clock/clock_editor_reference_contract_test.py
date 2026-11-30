"""Wiring checks against original S Duos c61-live-editor.png; runtime geometry belongs to parent."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[2] / 'launcher/clock/src/main/java/de/oxa/touchwiz/clock/ClockActivity.kt'


class EditorReferenceContracts(unittest.TestCase):
    def setUp(self):
        self.editor = SRC.read_text().split('private fun editAlarm(', 1)[1].split('private fun tones()', 1)[0]

    def test_editor_body_is_black_not_launcher_textured_background(self):
        panel = self.editor.split('val panel=', 1)[1].split('val is24=', 1)[0]
        self.assertIn('setBackgroundColor(Color.BLACK)', panel)
        self.assertNotIn('cp_tw_background_holo_dark', panel)

    def test_header_has_up_and_original_clock_without_truncating_title(self):
        header = self.editor.split('// Header:', 1)[1].split('panel.addView(header,', 1)[0]
        self.assertIn('cp_icon', header)
        self.assertIn('homeAsUpIndicator', header)
        self.assertIn('contentDescription="Zurück"', header)
        self.assertNotIn('"Alarm erstellen"', header)
        self.assertNotIn('"Alarm bearbeiten"', header)
        self.assertIn('headerButton("Abbrechen")', header)
        self.assertIn('headerButton("Speichern")', header)

    def test_repeat_days_monday_first_with_red_sunday_right(self):
        days = self.editor.split('val dayRow=', 1)[1].split('form.addView(dayRow,', 1)[0]
        self.assertIn('intArrayOf(0,1,2,3,4,5,6)', days)
        self.assertIn('arrayOf("M","D","M","D","F","S","S")', days)
        self.assertIn('if(i==6)', days)
        self.assertIn('"Montag","Dienstag","Mittwoch","Donnerstag","Freitag","Samstag","Sonntag"', days)

    def test_arrow_time_editor_keeps_12_and_24_hour_conversion(self):
        self.assertNotIn('TimePicker(this)', self.editor)
        self.assertIn('S3NumberPicker(this,if(is24)0 else 1,if(is24)23 else 12,"Stunden")', self.editor)
        self.assertIn('S3NumberPicker(this,0,59,"Minuten")', self.editor)
        self.assertIn('ClockEditorTime.displayHour(original.hour,is24)', self.editor)
        self.assertIn('ClockEditorTime.hour24(hourPicker.value,is24,isPm)', self.editor)
        self.assertIn('minute=minutePicker.value', self.editor)
        self.assertIn('ClockEditorTime.changesPeriod(', self.editor)
        self.assertIn('period.visibility=if(is24)View.GONE else View.VISIBLE', self.editor)
        adapter = SRC.read_text().split('private fun styleSduosTimePicker(', 1)[1].split('private fun editAlarm(', 1)[0]
        self.assertIn('cp_fw_tw_numberpicker_up_normal_holo_dark', adapter)
        self.assertIn('cp_fw_tw_numberpicker_down_normal_holo_dark', adapter)
        self.assertIn('textSize=35f', adapter)

    def test_picker_matches_verified_87x162_framework_geometry(self):
        self.assertIn('LinearLayout.LayoutParams(dp(87),dp(162))', self.editor)
        self.assertIn('S3.dp(this@ClockActivity,2.5f)', self.editor)
        self.assertIn('setPadding(0,dp(10),0,dp(10))', self.editor)
        self.assertNotIn('dp(172)', self.editor)

    def test_switch_rows_use_editor_22_14_grey_hierarchy_and_wrap(self):
        switch = self.editor.split('fun switchRow', 1)[1].split('fun snoozeText', 1)[0]
        self.assertIn('S3.title(this,label,22f,0xFFC8C8C8.toInt())', switch)
        self.assertIn('S3.title(this,value,14f,0xFF6B6B6B.toInt())', switch)
        self.assertIn('maxLines=2', switch)
        self.assertIn('setSingleLine(false)', switch)

    def test_repeat_block_uses_123dp_and_disables_label_with_checkbox(self):
        repeat = self.editor.split('val weekly=TwCheck', 1)[1].split('val (typeRow,typeValue)', 1)[0]
        self.assertIn('dp(123)', repeat)
        self.assertIn('minimumHeight=0', repeat)
        self.assertIn('weekLabel', repeat)
        self.assertIn('weekly.isEnabled=days!=0', repeat)
        self.assertIn('weekLabel.setTextColor', repeat)
        self.assertIn('arrayOf("M","D","M","D","F","S","S")', repeat)

    def test_volume_uses_original_audio_asset_selector(self):
        volume = self.editor.split('val volume=', 1)[1].split('val (toneRow,toneValue)', 1)[0]
        self.assertIn('cp_fw_tw_ic_audio_vol_holo_dark', volume)
        self.assertIn('cp_fw_tw_ic_audio_vol_holo_dark_dim', volume)
        self.assertNotIn('cp_progress_slider_volume_icon_left', volume)

    def test_empty_alarm_anchors_compensate_for_56dp_create_header(self):
        alarm = SRC.read_text().split('private fun alarmView()', 1)[1].split('private fun deleteAlarm', 1)[0]
        self.assertIn('topMargin=dp(61)', alarm)
        self.assertIn('alpha=.45f', alarm)
        self.assertIn('topMargin=dp(239)', alarm)
        self.assertNotIn('alpha=.7f', alarm)

    def test_type_and_tone_use_touchwiz_list_dialogs(self):
        self.assertIn('sduosChoiceDialog("Alarmtyp"', self.editor)
        self.assertIn('sduosListDialog("Alarmton"', SRC.read_text())
        self.assertIn('"Töne","Zu Eigene Dateien wechseln"', SRC.read_text())

    def test_snooze_and_smart_use_fullscreen_subpages_and_smart_notice_preference(self):
        self.assertIn('showEditorSubpage(', self.editor)
        self.assertIn('Nicht erneut anzeigen', self.editor)
        self.assertIn('smart_alarm_notice_dismissed', self.editor)
        self.assertIn('Radio', self.editor)


if __name__ == '__main__':
    unittest.main(verbosity=2)
