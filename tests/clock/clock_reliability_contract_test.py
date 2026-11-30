"""Adapter wiring contracts; these are NOT Android runtime/instrumentation tests."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / 'launcher/clock/src/main/java/de/oxa/touchwiz/clock'


def section(filename, start, end):
    text = (SRC / filename).read_text()
    return text.split(start, 1)[1].split(end, 1)[0]


class ReliabilityContracts(unittest.TestCase):
    def test_desk_ui_saves_use_validated_transaction_and_report_failure(self):
        text = section('DeskClockView.kt', 'private fun save(', 'private fun dp(')
        self.assertIn('DeskPreferenceTransaction.save(', text)
        self.assertIn('catch (e: Exception)', text)
        self.assertIn('return false', text)
        self.assertNotIn('throw e', text)
        self.assertIn('putStringSet', text)
        self.assertIn('putBoolean', text)
        self.assertIn('putInt', text)
        self.assertIn('putLong', text)
        self.assertIn('putFloat', text)

    def test_image_result_checks_save_and_cleanup_reads_persisted_references(self):
        text = section('DeskClockView.kt', 'fun onImageResult(', 'override fun onAttachedToWindow(')
        self.assertIn('check(save(', text)
        cleanup = section('DeskClockView.kt', 'private fun releaseUncommittedImageUris(', 'private fun label(')
        self.assertIn('readOptions().images', cleanup)
        self.assertNotIn('emptyList()', cleanup)
        self.assertNotIn('options.images', cleanup)

    def test_tone_cleanup_requires_real_alarm_and_desk_reads(self):
        text = section('ClockActivity.kt', 'private fun savedDeskImages(', 'private fun discardPendingToneUris(')
        self.assertIn('DeskPrefsCodec.decode(getSharedPreferences("desk_clock", MODE_PRIVATE).all).images', text)
        self.assertIn('UriPermissionModel.releaseFromStores(', text)
        self.assertNotIn('emptyList()', text)
        self.assertNotIn('mapNotNull', text)

    def test_bulk_delete_releases_grants_even_after_partial_failure(self):
        text = section('ClockActivity.kt', '"Löschen"->{', '"Sortieren"->')
        self.assertIn('finally', text)
        self.assertIn('releaseUnusedToneUris(', text)
        self.assertIn('.tone', text)

    def test_image_delivery_waits_for_attached_current_desk(self):
        result = section('ClockActivity.kt', 'if(request==420)', 'if(request!=730)')
        self.assertIn('pendingDeskImage=Intent(data)', result)
        self.assertIn('deliverDeskImage()', result)
        text = section('ClockActivity.kt', 'private fun deliverDeskImage()', 'private fun isDataError(')
        self.assertIn('isAttachedToWindow', text)
        self.assertIn('desk===target', text)
        self.assertIn('pendingDeskImage=null', text)
        self.assertIn('erneut auswählen', text)
        state = section('ClockActivity.kt', 'override fun onSaveInstanceState(', 'override fun onResume(')
        self.assertIn('pending_desk_image', state)
        create = section('ClockActivity.kt', 'override fun onCreate(', 'override fun onNewIntent(')
        self.assertIn('pending_desk_image', create)
        self.assertNotIn('takePersistableUriPermission', text)

    def test_alarm_save_failure_restores_tone_and_visible_label(self):
        save = section('ClockActivity.kt', 'val saved = try {', 'original=saved')
        self.assertIn('tone=previousTone', save)
        self.assertIn('toneValue.text=toneLabel(previousTone)', save)
        self.assertIn('releaseUnusedToneUris(pending)', save)

    def test_missing_audio_document_provider_is_handled(self):
        choose = section('ClockActivity.kt', 'private fun chooseTone(', 'private fun previewTone(')
        self.assertIn('runCatching { startActivityForResult(', choose)
        self.assertIn('onFailure', choose)
        self.assertIn('pendingTone=null', choose)
        self.assertIn('Kein Dokument-Audioanbieter verfügbar', choose)

    def test_landscape_timer_compacts_keypad_and_can_scroll_all_actions(self):
        timer = section('ClockActivity.kt', 'private fun timerView()', 'private fun showMenu(')
        self.assertIn('Configuration.ORIENTATION_LANDSCAPE', timer)
        self.assertIn('ClockTimerLayout.keys(landscape)', timer)
        self.assertIn('"start"->', timer)
        self.assertIn('ScrollView(this).apply', timer)
        self.assertIn('addView(outer,', timer)
        self.assertIn('if(!landscape) outer.addView(View(this)', timer)
        self.assertIn('if(landscape) timerLandscapeButtons(', timer)
        self.assertIn('else sduosButtonBar(', timer)
        self.assertIn('dp(320),dp(228)', timer)

    def test_picker_mode_write_cannot_overwrite_corrupt_raw(self):
        choose = section('DeskClockView.kt', 'private fun chooseWallpaper()', 'private fun loadWallpaper()')
        begin = choose.split('3, 4 -> {', 1)[1].split('val intent =', 1)[0]
        self.assertIn('DeskPrefsCodec.decode(before)', begin)
        self.assertIn('commit()', begin)
        self.assertIn('getOrElse', begin)
        self.assertIn('return@setItems', begin)
        self.assertLess(begin.index('DeskPrefsCodec.decode(before)'), begin.index('prefs.edit()'))
        self.assertIn('writePrefs(before)', begin)


if __name__ == '__main__':
    unittest.main(verbosity=2)
