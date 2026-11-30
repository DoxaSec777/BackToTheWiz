"""Source wiring contracts only: parent must verify real system Back/IME on Android."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / 'launcher/clock/src/main/java/de/oxa/touchwiz/clock'


def function_body(source, declaration):
    """Extract this adapter's brace-delimited function, including nested lambdas."""
    match = re.search(declaration, source)
    if match is None:
        raise AssertionError(f'Missing navigation contract: {declaration}')
    start = source.index('{', match.end())
    depth = 1
    end = start + 1
    while depth and end < len(source):
        depth += (source[end] == '{') - (source[end] == '}')
        end += 1
    if depth:
        raise AssertionError('Unbalanced Kotlin function body')
    return source[start + 1:end - 1]


class WorldBackContracts(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.activity = (SRC / 'ClockActivity.kt').read_text()
        cls.world = (SRC / 'WorldClockView.kt').read_text()

    def test_picker_back_consumption_is_public_narrow_and_one_shot(self):
        self.assertNotRegex(self.world, r'private\s+fun\s+consumeBack\(')
        consume = function_body(self.world, r'\bfun consumeBack\(\): Boolean')
        self.assertRegex(consume, r'if\s*\(pickerOverlay == null\)\s*return false')
        self.assertLess(consume.index('return false'), consume.index('closeCityPicker()'))
        self.assertLess(consume.index('closeCityPicker()'), consume.index('return true'))
        self.assertNotIn('finish(', consume)
        self.assertNotIn('showTab(', consume)

    def test_modern_and_legacy_back_share_current_mounted_world_dispatch(self):
        create = function_body(self.activity, r'override fun onCreate\(state:Bundle\?\)')
        self.assertRegex(create, r'if\(Build.VERSION.SDK_INT>=33\).*registerOnBackInvokedCallback\(android\.window\.OnBackInvokedDispatcher\.PRIORITY_DEFAULT\)\s*\{\s*handleSystemBack\(\)\s*\}')
        legacy = function_body(self.activity, r'override fun onBackPressed\(\)')
        self.assertEqual(legacy.strip(), 'handleSystemBack()')
        dispatch = function_body(self.activity, r'private fun handleSystemBack\(\)')
        self.assertIn('::body.isInitialized', dispatch)
        self.assertIn('body.getChildAt(0) as? WorldClockView', dispatch)
        self.assertRegex(dispatch, r'if\s*\(world\?\.consumeBack\(\)\s*==\s*true\)\s*return')
        self.assertLess(dispatch.index('consumeBack()'), dispatch.index('finish()'))
        self.assertEqual(dispatch.count('finish()'), 1)
        self.assertNotIn('showTab(', dispatch)
        self.assertNotIn('renderTab(', dispatch)
        self.assertNotRegex(dispatch, r'selected\s*=')

    def test_without_picker_preserves_modern_finish_and_legacy_framework_exit(self):
        dispatch = function_body(self.activity, r'private fun handleSystemBack\(\)')
        self.assertRegex(dispatch, r'if\(Build.VERSION.SDK_INT>=33\) finish\(\) else super\.onBackPressed\(\)')

    def test_close_restores_tabs_and_is_shared_by_up_selection_detach(self):
        close = function_body(self.world, r'private fun closeCityPicker\(\)')
        self.assertIn('pickerOverlay?.let { page.removeView(it) }', close)
        self.assertIn('pickerOverlay = null', close)
        self.assertIn('pickerTabs?.visibility = pickerTabsVisibility', close)
        self.assertIn('pickerTabs = null', close)
        picker = function_body(self.world, r'private fun showCityPicker\(\)')
        self.assertIn('setOnClickListener { closeCityPicker() }', picker)
        self.assertIn('if (addCity(matches[position])) closeCityPicker()', picker)
        detach = function_body(self.world, r'override fun onDetachedFromWindow\(\)')
        self.assertIn('closeCityPicker()', detach)

    def test_ime_keeps_native_first_back_priority(self):
        # PRIORITY_DEFAULT lets the IME consume first; do not intercept keys/pre-IME
        # or use PRIORITY_OVERLAY, which would steal Back from the search keyboard.
        self.assertNotIn('PRIORITY_OVERLAY', self.activity)
        for source in (self.activity, self.world):
            self.assertNotRegex(source, r'override fun (?:dispatchKeyEvent|onKeyPreIme|onKeyDown|onKeyUp)\(')
            self.assertNotIn('KEYCODE_BACK', source)
        dispatch = function_body(self.activity, r'private fun handleSystemBack\(\)')
        consume = function_body(self.world, r'\bfun consumeBack\(\): Boolean')
        for body in (dispatch, consume):
            self.assertNotIn('hideSoftInput', body)
            self.assertNotIn('requestDismissKeyguard', body)
            self.assertNotIn('FLAG_DISMISS_KEYGUARD', body)
            self.assertNotIn('setShowWhenLocked', body)


if __name__ == '__main__':
    unittest.main(verbosity=2)
