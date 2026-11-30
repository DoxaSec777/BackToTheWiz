//! Geräteprofil: skaliert die Originalmaße des Galaxy S3 (GT-I9300, Android 4.3,
//! SecLauncher2 `values-sw359dp-xhdpi-v13`) auf das Zielgerät.
//!
//! Alle Werte sind dp. Bezugsrahmen ist der Inhaltsbereich unterhalb der Statusleiste
//! und oberhalb der Navigationsleiste.

use serde::Serialize;

/// Originalwerte aus der Firmware (dimens.xml / integers.xml / styles.xml).
pub mod s3 {
    pub const SCREEN_W: f32 = 360.0;
    pub const HOME_COLS: u32 = 4; // home_cellCountX
    pub const HOME_ROWS: u32 = 4; // home_cellCountY
    pub const HOME_CELL_W: f32 = 80.0; // home_cellWidth_port
    pub const HOME_CELL_H: f32 = 100.0; // home_cellHeight_port
    pub const HOME_GAP_X: f32 = 10.0; // home_cellGapX_port
    pub const HOME_GAP_Y: f32 = 9.0; // home_cellGapY_port
    pub const HOME_PAGE_TOP: f32 = 24.0; // home_pageMarginPlusPaddingTop
    /// home_pageIndicatorTop (472) - Rasterende (24 + 4*100 + 3*9 = 451)
    pub const INDICATOR_GAP_ABOVE: f32 = 21.0;
    /// Hotseat-Oberkante (615 - 100) - Indikatorende (472 + 16)
    pub const INDICATOR_GAP_BELOW: f32 = 27.0;
    pub const INDICATOR_SIZE: f32 = 16.0; // pageindicator.9.png, 32 px @ xhdpi
    pub const INDICATOR_GAP: f32 = 12.0; // home_pageIndicatorGap
    pub const INDICATOR_GROW: f32 = 3.0; // pageindicator_grow_by
    pub const HOTSEAT_H: f32 = 100.0; // hotseat_barSize
    pub const HOTSEAT_CELL_W: f32 = 72.0; // hotseat_cellWidth
    pub const HOTSEAT_CELLS: u32 = 5; // hotseat_cellCountX
    pub const ICON: f32 = 48.0; // app_icon_size
    pub const LABEL: f32 = 13.0; // HomeIcon textSize
    pub const ICON_PAD_TOP: f32 = 8.0; // HomeIcon paddingTop
    pub const DRAWABLE_PAD: f32 = 4.0; // HomeIcon drawablePadding
    pub const MENU_TITLE_H: f32 = 48.0; // menu_titleHeight
    pub const MENU_TAB_TEXT: f32 = 19.0; // tab_text_size
    pub const MENU_COLS: u32 = 4; // menuAppsGrid_cellCountX
    pub const MENU_ROWS: u32 = 5; // menuAppsGrid_cellCountY
    pub const MENU_CELL_W: f32 = 82.0;
    pub const MENU_CELL_H: f32 = 94.0;
    pub const MENU_GAP_X: f32 = 4.0;
    pub const MENU_GAP_Y: f32 = 2.0;
    pub const MENU_PAGE_TOP: f32 = 27.0; // menuAppsGrid_pageMarginPlusPaddingTop
    /// Abstand Rasterende -> Indikator (menu_pageIndicatorTop 520 + Titel 48 - Rasterende 553)
    pub const MENU_INDICATOR_GAP: f32 = 15.0;
    /// Bereich unter dem App-Raster bis zum Fensterende (615 - 553)
    pub const MENU_BOTTOM_BAND: f32 = 62.0;
    pub const EDIT_BAR_H: f32 = 70.0; // home_editDragBarSize
    pub const DEFAULT_PAGES: u32 = 7; // config_workspaceDefaultScreenCount
    pub const MAX_PAGES: u32 = 7; // config_workspaceMaxScreenCount
    pub const DEFAULT_HOME_PAGE: u32 = 3; // config_workspaceDefaultHomeScreenIndex
}

#[derive(Debug, Clone, Copy, Serialize, PartialEq)]
pub struct Grid {
    pub cols: u32,
    pub rows: u32,
    pub cell_w: f32,
    pub cell_h: f32,
    pub gap_x: f32,
    pub gap_y: f32,
    /// linker Rand des Rasters
    pub left: f32,
    /// obere Kante des Rasters (relativ zum Seitenursprung)
    pub top: f32,
}

impl Grid {
    pub fn width(&self) -> f32 {
        self.cols as f32 * self.cell_w + (self.cols.saturating_sub(1)) as f32 * self.gap_x
    }
    pub fn height(&self) -> f32 {
        self.rows as f32 * self.cell_h + (self.rows.saturating_sub(1)) as f32 * self.gap_y
    }
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Profile {
    pub scale: f32,
    pub width: f32,
    pub height: f32,
    pub home: Grid,
    pub indicator_top: f32,
    pub indicator_size: f32,
    pub indicator_gap: f32,
    pub indicator_grow: f32,
    pub hotseat_top: f32,
    pub hotseat_h: f32,
    pub hotseat_cell_w: f32,
    pub hotseat_cells: u32,
    pub icon_size: f32,
    pub label_size: f32,
    pub icon_pad_top: f32,
    pub drawable_pad: f32,
    pub label_shadow_radius: f32,
    pub label_shadow_dy: f32,
    pub menu_title_h: f32,
    pub menu_tab_text: f32,
    pub menu: Grid,
    pub menu_indicator_top: f32,
    pub edit_bar_h: f32,
}

#[derive(Debug, Clone, Copy)]
pub struct ProfileInput {
    pub width_dp: f32,
    pub height_dp: f32,
    pub inset_top_dp: f32,
    pub inset_bottom_dp: f32,
    /// 0 = automatisch, sonst feste Zeilenzahl (z. B. 4 = Original-S3)
    pub home_rows: u32,
    /// 0 = automatisch
    pub menu_rows: u32,
}

fn fit_rows(avail: f32, cell: f32, gap: f32, min: u32, max: u32) -> u32 {
    if cell <= 0.0 {
        return min;
    }
    let n = ((avail + gap) / (cell + gap)).floor();
    let n = if n.is_finite() && n > 0.0 { n as u32 } else { min };
    n.clamp(min, max)
}

pub fn compute(input: ProfileInput) -> Profile {
    let w = input.width_dp.max(200.0);
    let usable = (input.height_dp - input.inset_top_dp - input.inset_bottom_dp).max(300.0);
    let s = (w / s3::SCREEN_W).clamp(0.6, 3.0);

    // ---------- Startbildschirm ----------
    let hotseat_h = s3::HOTSEAT_H * s;
    let band = (s3::INDICATOR_GAP_ABOVE + s3::INDICATOR_SIZE + s3::INDICATOR_GAP_BELOW) * s;
    let top0 = s3::HOME_PAGE_TOP * s;
    let mut cell_h = s3::HOME_CELL_H * s;
    let gap_y = s3::HOME_GAP_Y * s;
    let avail = (usable - hotseat_h - band - top0).max(cell_h);
    let rows = if input.home_rows > 0 {
        input.home_rows.clamp(3, 8)
    } else {
        fit_rows(avail, cell_h, gap_y, s3::HOME_ROWS, 7)
    };
    let mut grid_h = rows as f32 * cell_h + (rows - 1) as f32 * gap_y;
    if grid_h > avail {
        // erzwungene Zeilenzahl passt nicht: Zellen stauchen
        cell_h = (avail - (rows - 1) as f32 * gap_y) / rows as f32;
        grid_h = avail;
    }
    let spare = (avail - grid_h).max(0.0);
    let cols = s3::HOME_COLS;
    let cell_w = s3::HOME_CELL_W * s;
    let gap_x = s3::HOME_GAP_X * s;
    let grid_w = cols as f32 * cell_w + (cols - 1) as f32 * gap_x;
    let home = Grid {
        cols,
        rows,
        cell_w,
        cell_h,
        gap_x,
        gap_y,
        left: ((w - grid_w) / 2.0).max(0.0),
        top: top0 + spare / 2.0,
    };
    let hotseat_top = usable - hotseat_h;
    let indicator_top = hotseat_top - (s3::INDICATOR_GAP_BELOW + s3::INDICATOR_SIZE) * s;

    // ---------- Anwendungsmenü ----------
    let title_h = s3::MENU_TITLE_H * s;
    let mtop0 = s3::MENU_PAGE_TOP * s;
    let mcell_h = s3::MENU_CELL_H * s;
    let mgap_y = s3::MENU_GAP_Y * s;
    let mband = s3::MENU_BOTTOM_BAND * s;
    let mavail = (usable - title_h - mtop0 - mband).max(mcell_h);
    let mrows = if input.menu_rows > 0 {
        input.menu_rows.clamp(3, 9)
    } else {
        fit_rows(mavail, mcell_h, mgap_y, s3::MENU_ROWS, 8)
    };
    let mgrid_h = mrows as f32 * mcell_h + (mrows - 1) as f32 * mgap_y;
    let mspare = (mavail - mgrid_h).max(0.0);
    let mcell_w = s3::MENU_CELL_W * s;
    let mgap_x = s3::MENU_GAP_X * s;
    let mgrid_w = s3::MENU_COLS as f32 * mcell_w + (s3::MENU_COLS - 1) as f32 * mgap_x;
    let menu = Grid {
        cols: s3::MENU_COLS,
        rows: mrows,
        cell_w: mcell_w,
        cell_h: mcell_h,
        gap_x: mgap_x,
        gap_y: mgap_y,
        left: ((w - mgrid_w) / 2.0).max(0.0),
        top: mtop0 + mspare / 3.0,
    };
    let menu_indicator_top =
        title_h + menu.top + mgrid_h + s3::MENU_INDICATOR_GAP * s + mspare / 3.0;

    Profile {
        scale: s,
        width: w,
        height: usable,
        home,
        indicator_top,
        indicator_size: s3::INDICATOR_SIZE * s,
        indicator_gap: s3::INDICATOR_GAP * s,
        indicator_grow: s3::INDICATOR_GROW * s,
        hotseat_top,
        hotseat_h,
        hotseat_cell_w: s3::HOTSEAT_CELL_W * s,
        hotseat_cells: s3::HOTSEAT_CELLS,
        icon_size: s3::ICON * s,
        label_size: s3::LABEL * s,
        icon_pad_top: s3::ICON_PAD_TOP * s,
        drawable_pad: s3::DRAWABLE_PAD * s,
        // TextView-Schatten im Original: radius 4 px, dy 2 px bei xhdpi (2.0 px/dp)
        label_shadow_radius: 2.0 * s,
        label_shadow_dy: 1.0 * s,
        menu_title_h: title_h,
        menu_tab_text: s3::MENU_TAB_TEXT * s,
        menu,
        menu_indicator_top,
        edit_bar_h: s3::EDIT_BAR_H * s,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn approx(a: f32, b: f32) -> bool {
        (a - b).abs() < 0.01
    }

    #[test]
    fn original_s3_reproduces_firmware_layout() {
        // GT-I9300: 360 x 640 dp, Statusleiste 25 dp, Hardwaretasten
        let p = compute(ProfileInput {
            width_dp: 360.0,
            height_dp: 640.0,
            inset_top_dp: 25.0,
            inset_bottom_dp: 0.0,
            home_rows: 0,
            menu_rows: 0,
        });
        assert!(approx(p.scale, 1.0));
        assert_eq!(p.home.rows, 4);
        assert_eq!(p.home.cols, 4);
        assert!(approx(p.home.top, 24.0));
        assert!(approx(p.home.left, 5.0));
        assert!(approx(p.indicator_top, 472.0));
        assert!(approx(p.hotseat_top, 515.0));
        assert_eq!(p.menu.rows, 5);
        assert!(approx(p.menu.left, 10.0));
        assert!(approx(p.menu_indicator_top, 568.0));
    }

    #[test]
    fn pixel_9_pro_xl_gets_extra_rows() {
        // 1344 x 2992 px @ 480 dpi = 448 x 997.3 dp, Gestennavigation
        let p = compute(ProfileInput {
            width_dp: 448.0,
            height_dp: 997.3,
            inset_top_dp: 48.0,
            inset_bottom_dp: 24.0,
            home_rows: 0,
            menu_rows: 0,
        });
        assert!(p.scale > 1.2 && p.scale < 1.3);
        assert_eq!(p.home.rows, 5);
        assert_eq!(p.menu.rows, 6);
        assert!(p.home.top + p.home.height() <= p.indicator_top);
        assert!(p.indicator_top + p.indicator_size <= p.hotseat_top);
    }

    #[test]
    fn forced_original_grid() {
        let p = compute(ProfileInput {
            width_dp: 448.0,
            height_dp: 997.3,
            inset_top_dp: 48.0,
            inset_bottom_dp: 24.0,
            home_rows: 4,
            menu_rows: 5,
        });
        assert_eq!(p.home.rows, 4);
        assert_eq!(p.menu.rows, 5);
    }
}
