#!/usr/bin/env python3
"""Standalone source contracts, not rendering/device evidence. Run one audit at a time."""
from pathlib import Path
import sys

root = Path(__file__).resolve().parent
view = (root / 'src/main/java/de/oxa/touchwiz/clock/WorldClockView.kt').read_text()
model = (root / 'src/main/java/de/oxa/touchwiz/clock/WorldModel.kt').read_text()
count = 0

def require(ok, label):
    global count
    count += 1
    assert ok, label

selection = sys.argv[1] if len(sys.argv) > 1 else 'all'
if selection in ('A19', 'all'):
    empty = view[view.index('if (cities.isEmpty()) {'):view.index('cities.forEach { item ->')]
    require('cp_nocity_normal_n_focus' in empty, 'A19: selector normal must be nocity_normal_n_focus, not nocity')
    require('Tippen Sie oben' not in empty, 'A19: no invented empty-state paragraph')
    require('Gravity.CENTER' in empty and 'page.addView(emptyOverlay' in view, 'A19: center overlay across full tab page including subheader')
    require('setPadding(dp(24), dp(46)' not in empty, 'A19: no guessed top padding')
    require('dp(112), dp(112)' in empty and 'Keine Städte' in empty, 'A19: original 168px hdpi graphic and label only')
if selection in ('A20', 'all'):
    rows = view[view.index('cities.forEach { item ->'):view.index('private fun country')]
    require('flagView' not in rows, 'A20: main rows have no fixed emoji flag column')
    require('"${item.city.name} / ${country(item.city)}"' in rows, 'A20: main row shows city / localized country')
    require('originalDatePattern(): String = "E d MMM, yyyy"' in model, 'A20: original date pattern is E d MMM, yyyy')
    require('rowHeightDp = 92' in model, 'A20: model retains original 92dp row')
    require('cp_clock_white' in view and 'world_clock_black_hour' in view, 'A20: original clock graphics remain used')
if selection in ('A21', 'all'):
    picker = view[view.index('private fun showCityPicker'):view.index('override fun onAttachedToWindow')]
    require('AlertDialog' not in picker, 'A21: picker is a fullscreen view, not a dialog')
    require('dp(50)' in picker, 'A21: original 50dp search/header metric')
    require('cp_flag_' in picker and 'WorldModel.gmtLabel' in picker, 'A21: picker uses bitmap flags and GMT subtitle')
    require('A-Z' in picker or 'ABCDEFGHIJKLMNOPQRSTUVWXYZ' in picker, 'A21: picker has an A-Z index')
    require('standort' in picker.lower() and 'kein gps' in picker.lower(), 'A21: location control is honest and does not invent GPS')
    require('cp_worldclock_header_icon' in picker, 'A21: picker uses original world-clock header icon')
    require('cp_worldclock_current_button' in picker, 'A21: picker uses original location bitmap selector')
    require('Städte suchen' in picker, 'A21: original search hint')
print(f'WorldStyleContract {selection}: {count} assertions passed')
