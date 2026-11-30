# S3 notification panel (Android 4.3, I9300XXUGOL2) – reference measurements

Sources: `firmware-work/decoded/SystemUI/res/layout/{status_bar_expanded,status_bar_expanded_header,
flip_settings,tw_quick_setting_button,status_bar_toggle_slider,carrier_label_layout}.xml`,
`jadx/SystemUI/.../policy/quicksetting/*`, `jadx/SecSettingsProvider/.../DatabaseHelper.java`,
screenshots of a real S3 on 4.3 (720x1280, xhdpi): `firmware-work/reference/s3-43-panel/orin_*.png`
(orin_2 = panel with notifications, orin_4 = grid/edit view, orin_1 = edit page). Not included in the repository.

All values in dp (screenshot pixels / 2):
- Background fully #000000. The panel covers the status bar.
- Header 39: clock on the left (Roboto Light 32, white, left margin 4, top -3, small AM/PM), date 13 #cbcbcb
  UPPERCASE, pattern `E, d. MMMM` (de), spacing 8, bottom 4. On the right two 55-wide buttons with a 1x25
  divider (tw_quick_panel_plnm_setting_dv, top/bottom 7):
  normal = [gear ic_notify_quicksettings → Settings] | [grid ic_notify_settings → grid view]
  grid   = [pen ic_notify_edit → edit page]           | [list ic_notify_open → back]
- Quick settings: height 92, 5 buttons visible, width (W - 4*1)/5, gap 1 (black),
  horizontally scrollable (10 active buttons). Button: 9-patch background (#112631), icon 46 high
  (top 2), label 13 #9eb2c3 (31 high, top 2, line spacing -3), LED bar 11 high
  (padding 2/2/2/3): on #8cd700 (tw_quick_panel_on), off #526573, dimmed.
  Grid view: all buttons in 5 columns, row gap 1.
- Brightness 55 + 1 divider: sun 29x25 (left 15, right 5), SeekBar (padding 20/30),
  checkbox 30 + "Auto" 45 wide on the right, 15, #d7d7d7.
- Category bar 28, #303b43, text 17 #adc1d6, left 11: "Keine Benachrichtigungen", "Aktuell",
  "Benachrichtigungen" + "Löschen" button (btn_default_small, 123 wide, right 4, 17 white).
- Row min 64, background black / pressed #02556a; icon 40 (left 7, top 12, right 8), text column from 55,
  title 20 #e6e6e6, text 15 #9b9b9b, info 12 #999999, time 15 #9b9b9b right-aligned, right 8.
  Divider between rows 1 dp: top #3f464f, bottom #010101.
- Bottom: 0.4 line #405260, carrier label 24 (status_bar_bg_tile, 13 #999999, centered), handle 10
  (status_bar_close_off: grey bar #565656).
- Default order (getQuickSettingsList, S3 device filter): see `panel/PanelModel.kt`.
- Sound button: vibrate → silent → sound → vibrate; silent = LED off.
- Long press on a button opens the matching settings page.
