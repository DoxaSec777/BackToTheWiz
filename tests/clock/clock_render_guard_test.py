"""Failure-safe Activity adapter contracts (not Android runtime coverage)."""
from pathlib import Path
import unittest

SOURCE = Path(__file__).parents[2] / 'launcher/clock/src/main/java/de/oxa/touchwiz/clock/ClockActivity.kt'


class RenderGuardContracts(unittest.TestCase):
    def test_resume_separates_scheduling_failure_from_rendering(self):
        text = SOURCE.read_text().split('override fun onResume()', 1)[1].split('override fun onStop()', 1)[0]
        self.assertIn('ClockUiRecovery.resume(', text)
        self.assertIn('::isDataError', text)
        self.assertIn('::renderDataError', text)
        self.assertIn('::renderTab', text)
        self.assertNotIn('guarded { reschedule();renderTab() }', text)

    def test_render_tab_handles_both_backend_and_desk_corruption(self):
        text = SOURCE.read_text()
        self.assertIn('it is ClockDataException || it is DeskDataException', text)
        guard = text.split('private fun renderTab()', 1)[1].split('private fun renderTabUnsafe()', 1)[0]
        self.assertIn('ClockUiRecovery.tick(', guard)
        self.assertIn('::renderDataError', guard)
        self.assertIn('Die gespeicherten Daten wurden nicht überschrieben.', text)

    def test_ticker_wraps_store_reads_and_cancels_on_failure(self):
        text = SOURCE.read_text()
        ticker = text.split('private val ticker=', 1)[1].split('private fun dp(', 1)[0]
        self.assertIn('ClockUiRecovery.tick(', ticker)
        self.assertIn('::renderDataError', ticker)
        self.assertLess(ticker.index('ClockUiRecovery.tick('), ticker.index('stopwatch.elapsed()'))
        error = text.split('private fun renderDataError(', 1)[1].split('private fun checkScheduled()', 1)[0]
        self.assertIn('handler.removeCallbacks(ticker)', error)
        self.assertIn('activeTick=false', error)
        self.assertIn('desk=null', error)

    def test_schedule_error_banner_does_not_replace_usable_ui(self):
        text = SOURCE.read_text()
        self.assertIn('scheduleFailure?.let', text)
        self.assertIn('body.addView(view,', text)
        self.assertIn('Alarme konnten nicht geplant werden', text)


if __name__ == '__main__':
    unittest.main(verbosity=2)
