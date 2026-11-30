//! Windy Weather: Wetterpalette und ursprüngliche GL-Perspektive von WeatherWall.
//! Koordinaten/Texturzuordnung aus der privaten S3-Firmware, keine Samsung-Binärdaten im Git.
use serde::Serialize;

#[derive(Clone, Copy, Debug, Serialize, PartialEq)]
pub struct Palette {
    pub kind: &'static str,
    pub sky: &'static str,
    pub front: &'static str,
    pub back: &'static str,
    pub lawn: &'static str,
    pub cloud: u8,
    pub night_cover: bool,
    pub precipitation: &'static str,
}

pub fn palette(code: i32, day: bool) -> Palette {
    let kind = match code {
        0 | 1 => "clear",
        2 => "cloudy",
        3 => "dreary",
        45 | 48 => "fog",
        56 | 57 | 66 | 67 => "sleet",
        51..=55 | 61..=65 | 80..=82 => "rain",
        71..=77 | 85 | 86 => "snow",
        95..=99 => "thunder",
        _ => "cloudy",
    };
    let snow = matches!(kind, "snow" | "sleet");
    let (sky, front, back, lawn) = if !day {
        (
            if kind == "rain" {
                "ww_sky_03"
            } else {
                "ww_sky_02"
            },
            if snow { "ww_a_land_08" } else { "ww_a_land_03" },
            if snow { "ww_a_land_09" } else { "ww_a_land_04" },
            if snow { "ww_a_lawn_05" } else { "ww_a_lawn_02" },
        )
    } else if snow {
        ("ww_sky_03", "ww_a_land_06", "ww_a_land_07", "ww_a_lawn_04")
    } else if kind == "clear" || kind == "rain" {
        (
            if kind == "clear" {
                "ww_sky_01"
            } else {
                "ww_sky_04"
            },
            "ww_a_land_01",
            "ww_a_land_02",
            "ww_a_lawn_01",
        )
    } else {
        ("ww_sky_03", "ww_a_land_05", "ww_a_land_02", "ww_a_lawn_03")
    };
    Palette {
        kind,
        sky,
        front,
        back,
        lawn,
        cloud: match (kind, day) {
            ("clear", false) => 0,
            ("clear", true) => 1,
            ("dreary", _) | ("fog", true) => 3,
            _ => 2,
        },
        night_cover: !day && matches!(kind, "dreary" | "fog" | "rain" | "thunder" | "sleet"),
        precipitation: match kind {
            "rain" | "thunder" => "rain",
            "snow" => "snow",
            "sleet" => "sleet",
            _ => "none",
        },
    }
}

#[derive(Clone, Copy, Debug, Default, Serialize)]
pub struct Rect {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}
#[derive(Debug, Serialize)]
pub struct Layer {
    pub key: &'static str,
    pub rect: Rect,
}
#[derive(Debug, Serialize)]
pub struct Mill {
    pub index: usize,
    pub distance: u8,
    pub blade: Rect,
    pub pillar: Rect,
    pub hub: Rect,
    pub phase: f32,
    pub alpha: f32,
    pub flip: bool,
}
#[derive(Debug, Serialize)]
pub struct Scene {
    pub palette: Palette,
    pub day: bool,
    pub sky: Layer,
    pub back: Layer,
    pub front: Layer,
    pub lawn: Layer,
    pub mills: Vec<Mill>,
    pub degrees_per_second: f32,
}
pub fn scene(width: f32, height: f32, code: i32, day: bool) -> Result<Scene, &'static str> {
    if !width.is_finite()
        || !height.is_finite()
        || width <= 0.0
        || height <= 0.0
        || width > 16384.0
        || height > 16384.0
    {
        return Err("invalid_size");
    }
    let p = palette(code, day);
    let landscape = width > height;
    let stretch = if landscape { 1.7 } else { 1.0 };
    let project = |x: f32, y: f32, z: f32, w: f32, h: f32| {
        let k = height / (2.0 * -z * (22.5_f32.to_radians()).tan());
        Rect {
            x: width / 2.0 + k * x,
            y: height / 2.0 - k * y,
            w: w * k * stretch,
            h: h * k,
        }
    };
    let x = [
        -6.5, -3.5, -0.8, 8.5, 10.4, -7.9, -4.4, -0.2, 11.5, 12.0, -11.5, -6.0, -3.0,
    ];
    let y = [
        -2.8, -1.3, 2.2, 0.3, -1.1, -2.7, -2.75, -2.75, -2.5, -2.8, -3.5, -3.3, -3.2,
    ];
    let z = [
        -23.0, -23.0, -23.0, -23.0, -23.0, -24.05, -24.05, -24.05, -23.95, -23.95, -25.0, -25.0,
        -25.0,
    ];
    let s = [
        0.2, 0.35, 0.75, 0.5, 0.3, 0.15, 0.12, 0.12, 0.15, 0.09, 0.08, 0.08, 0.08,
    ];
    let distance = [0_u8, 0, 0, 0, 0, 1, 1, 1, 0, 0, 2, 2, 2];
    let dx = [
        -0.05, -0.1, -0.15, 0.1, 0.05, -0.02, -0.02, -0.05, 0.02, 0.02, -0.05, -0.05, -0.05,
    ];
    let dy = [
        -1.55, -2.7, -5.9, -3.9, -2.32, -1.18, -0.9, -0.9, -1.15, -0.7, -0.6, -0.6, -0.6,
    ];
    let alpha = [
        0.9, 0.9, 1.0, 1.0, 0.9, 1.0, 1.0, 1.0, 0.8, 0.8, 0.9, 0.9, 0.9,
    ];
    let phase = [
        0.0, 30.0, 60.0, 90.0, 120.0, 30.0, 60.0, 90.0, 120.0, 150.0, 60.0, 90.0, 120.0,
    ];
    let flip = [
        false, false, false, true, true, false, false, false, true, true, false, false, false,
    ];
    let mut mills = Vec::new();
    for i in 0..13 {
        if !landscape && ![1, 2, 5, 6, 7, 11, 12].contains(&i) {
            continue;
        }
        // Original mOffset=1 (config_enable_touch_event=false).
        let offset = 6.0 - 5.0 * [1.2, 0.5, 0.2][distance[i] as usize];
        mills.push(Mill {
            index: i,
            distance: distance[i],
            blade: project(x[i] + offset, y[i], z[i], 16.0 * s[i], 16.0 * s[i]),
            pillar: project(
                x[i] + dx[i] + offset,
                y[i] + dy[i],
                z[i] + 0.1,
                1.28 * s[i],
                16.0 * s[i],
            ),
            hub: project(x[i] + offset, y[i], z[i] - 0.1, 0.64 * s[i], 0.64 * s[i]),
            phase: phase[i],
            alpha: alpha[i],
            flip: flip[i],
        });
    }
    Ok(Scene {
        palette: p,
        day,
        sky: Layer {
            key: p.sky,
            rect: project(1.0, -2.3, -30.0, 32.0, 32.0),
        },
        back: Layer {
            key: p.back,
            rect: project(3.5, -5.2, -24.0, 28.8, 3.6),
        },
        front: Layer {
            key: p.front,
            rect: project(1.5, -6.4, -23.0, 28.0, 6.4),
        },
        lawn: Layer {
            key: p.lawn,
            rect: project(1.5, -4.3, -23.0, 28.0, 2.0),
        },
        mills,
        degrees_per_second: 1.2 / 0.028,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn portrait_mills_match_the_original_perspective() {
        let s = scene(720.0, 1280.0, 0, true).unwrap();
        assert_eq!(
            s.mills.iter().map(|m| m.index).collect::<Vec<_>>(),
            vec![1, 2, 5, 6, 7, 11, 12]
        );
        let main = s.mills.iter().find(|m| m.index == 2).unwrap();
        assert!((main.blade.x / 720.0 - 0.42536).abs() < 0.0001);
        assert!((main.blade.y / 1280.0 - 0.38454).abs() < 0.0001);
        assert!((main.blade.h / 1280.0 - 0.62979).abs() < 0.0001);
        assert!(main.pillar.y > main.blade.y);
    }

    #[test]
    fn invalid_viewports_are_rejected() {
        for (w, h) in [
            (0.0, 1280.0),
            (720.0, f32::NAN),
            (f32::INFINITY, 1000.0),
            (100000.0, 100000.0),
        ] {
            assert!(scene(w, h, 0, true).is_err());
        }
    }

    #[test]
    fn snow_rain_and_storm_use_the_original_palettes() {
        let snow = palette(73, false);
        assert_eq!(
            (snow.front, snow.back, snow.lawn, snow.precipitation),
            ("ww_a_land_08", "ww_a_land_09", "ww_a_lawn_05", "snow")
        );
        let rain = palette(63, false);
        assert_eq!(rain.sky, "ww_sky_03");
        assert!(rain.night_cover);
        assert_eq!(palette(95, true).kind, "thunder");
        assert_eq!(palette(67, true).precipitation, "sleet");
    }

    #[test]
    fn landscape_draws_all_mills_and_rotation_is_time_based() {
        let s = scene(1280.0, 720.0, 3, true).unwrap();
        assert_eq!(s.mills.len(), 13);
        assert!((s.degrees_per_second * 8.4 - 360.0).abs() < 0.001);
        for m in &s.mills {
            assert!(m.blade.w.is_finite() && m.blade.w > 0.0);
        }
    }

    #[test]
    fn clear_night_uses_original_night_textures() {
        let p = palette(0, false);
        assert_eq!(p.sky, "ww_sky_02");
        assert_eq!(p.front, "ww_a_land_03");
        assert_eq!(p.cloud, 0);
    }
}
