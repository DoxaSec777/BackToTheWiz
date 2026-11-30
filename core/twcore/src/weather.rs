//! Wetterdaten für die S3-Wetteruhr (AccuWeather-Optik).
//!
//! Quelle: Open-Meteo (frei, ohne Schlüssel). Die Oberfläche lädt die JSON-Antworten,
//! der Kern wertet sie aus und ordnet den WMO-Wettercode den S3-Grafiken zu:
//! Symbol `aw_fc_*`, Himmel `aw_sky_*`, Landschaft `aw_land_*`, Niederschlag `aw_fx_*`.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Place {
    pub name: String,
    pub admin: String,
    pub country: String,
    pub lat: f64,
    pub lon: f64,
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Weather {
    pub temp: i32,
    pub max: Option<i32>,
    pub min: Option<i32>,
    pub code: i32,
    pub is_day: bool,
    pub icon: String,
    pub sky: String,
    pub land: String,
    /// Niederschlagsebene über der Szene (Regen/Schnee) oder leer
    pub overlay: String,
    pub text: String,
}

#[derive(Deserialize)]
struct GeoResp {
    #[serde(default)]
    results: Vec<GeoResult>,
}

#[derive(Deserialize)]
struct GeoResult {
    name: String,
    latitude: f64,
    longitude: f64,
    #[serde(default)]
    country: String,
    #[serde(default)]
    admin1: String,
}

#[derive(Deserialize)]
struct ForecastResp {
    current: Current,
    #[serde(default)]
    daily: Option<Daily>,
}

#[derive(Deserialize)]
struct Current {
    temperature_2m: f64,
    weather_code: i32,
    #[serde(default = "day")]
    is_day: i32,
}

fn day() -> i32 {
    1
}

#[derive(Deserialize)]
struct Daily {
    #[serde(default)]
    temperature_2m_max: Vec<Option<f64>>,
    #[serde(default)]
    temperature_2m_min: Vec<Option<f64>>,
}

/// Alle Treffer der Ortssuche (Open-Meteo Geocoding API).
pub fn parse_places(json: &str) -> Result<Vec<Place>, String> {
    let r: GeoResp = serde_json::from_str(json).map_err(|e| e.to_string())?;
    Ok(r.results
        .into_iter()
        .filter(|g| g.latitude.is_finite() && g.longitude.is_finite())
        .map(|g| Place { name: g.name, admin: g.admin1, country: g.country, lat: g.latitude, lon: g.longitude })
        .collect())
}

/// Aktuelles Wetter (Open-Meteo Forecast API mit `current=temperature_2m,weather_code,is_day`).
pub fn parse_forecast(json: &str) -> Result<Weather, String> {
    let r: ForecastResp = serde_json::from_str(json).map_err(|e| e.to_string())?;
    if !r.current.temperature_2m.is_finite() {
        return Err("temperature".into());
    }
    let is_day = r.current.is_day != 0;
    let code = r.current.weather_code;
    let (icon, sky, land) = graphics(code, is_day);
    let overlay = overlay(code, is_day);
    let first = |v: &Vec<Option<f64>>| v.first().copied().flatten().filter(|t| t.is_finite()).map(|t| t.round() as i32);
    let (max, min) = match &r.daily {
        Some(d) => (first(&d.temperature_2m_max), first(&d.temperature_2m_min)),
        None => (None, None),
    };
    Ok(Weather {
        temp: r.current.temperature_2m.round() as i32,
        max,
        min,
        code,
        is_day,
        icon: icon.into(),
        sky: sky.into(),
        land: land.into(),
        overlay: overlay.into(),
        text: describe(code).into(),
    })
}

#[derive(Clone, Copy, PartialEq, Debug)]
enum Kind {
    Clear,
    Cloudy,
    Rain,
    Snow,
}

/// WMO-Code -> (Symbol, Himmel, Landschaft). Symbole = Original-Widget-Grafiken
/// `weather_forecast_NN` (benannt nach AccuWeather-Symbolcodes): 01_02 Sonne, 03_04_05 Sonne/Wolke,
/// 06_07_08 Wolken, 11 Nebel, 12_13_39_40 Schauer, 14 Schauer mit Sonne, 15_41_42 Gewitter,
/// 18 Regen, 19_43 Schneegriesel, 20_21 Schneeschauer mit Sonne, 22_23_44 Schnee,
/// 24_25_26 Eisregen, 29 Schneeregen, 33 klare Nacht, 34_35_36_37 Nacht mit Wolken, 38 Nacht bewölkt.
pub fn graphics(code: i32, is_day: bool) -> (&'static str, &'static str, &'static str) {
    let dn = |d: &'static str, n: &'static str| if is_day { d } else { n };
    let (icon, kind) = match code {
        0 => (dn("aw_fc_01_02", "aw_fc_33"), Kind::Clear),
        1 => (dn("aw_fc_01_02", "aw_fc_34_35_36_37"), Kind::Clear),
        2 => (dn("aw_fc_03_04_05", "aw_fc_34_35_36_37"), Kind::Cloudy),
        3 => (dn("aw_fc_06_07_08", "aw_fc_38"), Kind::Cloudy),
        45 | 48 => ("aw_fc_11", Kind::Cloudy),
        51 | 53 | 55 => ("aw_fc_12_13_39_40", Kind::Rain),
        61 | 63 | 65 => ("aw_fc_18", Kind::Rain),
        56 | 57 | 66 | 67 => ("aw_fc_24_25_26", Kind::Rain),
        71 | 73 | 75 => ("aw_fc_22_23_44", Kind::Snow),
        77 => ("aw_fc_19_43", Kind::Snow),
        80..=82 => (dn("aw_fc_14", "aw_fc_12_13_39_40"), Kind::Rain),
        85 | 86 => (dn("aw_fc_20_21", "aw_fc_19_43"), Kind::Snow),
        95..=99 => ("aw_fc_15_41_42", Kind::Rain),
        _ => (dn("aw_fc_06_07_08", "aw_fc_38"), Kind::Cloudy),
    };
    let (sky, land) = match (kind, is_day) {
        (Kind::Clear, true) => (if code == 0 { "aw_sky_clear_day" } else { "aw_sky_sunny_day" }, "aw_land_sunny_day"),
        (Kind::Clear, false) => ("aw_sky_sunny_night", "aw_land_sunny_night"),
        (Kind::Cloudy, true) => ("aw_sky_cloudy_day", "aw_land_cloudy_day"),
        (Kind::Cloudy, false) => ("aw_sky_cloudy_night", "aw_land_cloudy_night"),
        (Kind::Rain, true) => ("aw_sky_rain_day", "aw_land_rain_day"),
        (Kind::Rain, false) => ("aw_sky_rain_night", "aw_land_rain_night"),
        (Kind::Snow, true) => ("aw_sky_snow_day", "aw_land_snow_day"),
        (Kind::Snow, false) => ("aw_sky_snow_night", "aw_land_snow_night"),
    };
    (icon, sky, land)
}

/// Niederschlagsebene des Original-Widgets (weather_rain_*/weather_snow_*).
pub fn overlay(code: i32, is_day: bool) -> &'static str {
    match code {
        51..=67 | 80..=82 | 95..=99 => if is_day { "aw_fx_rain_day" } else { "aw_fx_rain_night" },
        71..=77 | 85 | 86 => if is_day { "aw_fx_snow_day" } else { "aw_fx_snow_night" },
        _ => "",
    }
}

pub fn describe(code: i32) -> &'static str {
    match code {
        0 => "Klar",
        1 => "Überwiegend klar",
        2 => "Teilweise bewölkt",
        3 => "Bedeckt",
        45 | 48 => "Nebel",
        51 | 53 | 55 => "Nieselregen",
        56 | 57 => "Gefrierender Niesel",
        61 | 63 => "Regen",
        65 => "Starker Regen",
        66 | 67 => "Gefrierender Regen",
        71 | 73 => "Schnee",
        75 => "Starker Schneefall",
        77 => "Schneegriesel",
        80..=82 => "Regenschauer",
        85 | 86 => "Schneeschauer",
        95 => "Gewitter",
        96 | 99 => "Gewitter mit Hagel",
        _ => "Unbekannt",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn places() {
        let p = parse_places(
            r#"{"results":[{"id":1,"name":"Berlin","latitude":52.52437,"longitude":13.41053,"country":"Deutschland","admin1":"Land Berlin"}],"generationtime_ms":0.5}"#,
        )
        .unwrap();
        assert_eq!(p.len(), 1);
        assert_eq!(p[0].name, "Berlin");
        assert_eq!(p[0].admin, "Land Berlin");
        assert!(parse_places(r#"{"generationtime_ms":0.5}"#).unwrap().is_empty());
        assert!(parse_places("kaputt").is_err());
    }

    #[test]
    fn forecast() {
        let w = parse_forecast(
            r#"{"latitude":52.5,"current":{"time":"2026-11-05T20:00","interval":900,"temperature_2m":6.6,"weather_code":61,"is_day":0},
                "daily":{"time":["2026-11-05"],"temperature_2m_max":[9.4],"temperature_2m_min":[3.5]}}"#,
        )
        .unwrap();
        assert_eq!((w.temp, w.max, w.min, w.code, w.is_day), (7, Some(9), Some(4), 61, false));
        assert_eq!((w.icon.as_str(), w.sky.as_str(), w.land.as_str()), ("aw_fc_18", "aw_sky_rain_night", "aw_land_rain_night"));
        assert_eq!(w.text, "Regen");
        assert_eq!(w.overlay, "aw_fx_rain_night");
        let w2 = parse_forecast(r#"{"current":{"temperature_2m":-0.4,"weather_code":0}}"#).unwrap();
        assert_eq!((w2.temp, w2.icon.as_str(), w2.sky.as_str(), w2.max), (0, "aw_fc_01_02", "aw_sky_clear_day", None));
    }

    #[test]
    fn every_code_has_graphics() {
        for code in 0..100 {
            for day in [true, false] {
                let (i, s, l) = graphics(code, day);
                assert!(i.starts_with("aw_fc_") && s.starts_with("aw_sky_") && l.starts_with("aw_land_"));
                let o = overlay(code, day);
                assert!(o.is_empty() || o.starts_with("aw_fx_"));
            }
        }
        assert_eq!(graphics(95, true).0, "aw_fc_15_41_42");
        assert_eq!(graphics(2, false).0, "aw_fc_34_35_36_37");
        assert_eq!(overlay(73, true), "aw_fx_snow_day");
        assert_eq!(overlay(3, true), "");
    }
}
