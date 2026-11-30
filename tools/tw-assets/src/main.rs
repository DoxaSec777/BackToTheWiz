//! tw-assets: übernimmt Symbole, Hintergründe, UI-Grafiken und Schriften aus der
//! entpackten Galaxy-S3-Firmware (GT-I9300, I9300XXUGOL2) in einen generierten
//! Ressourcen-Ordner des Android-Projekts.
//!
//! Die Samsung-Grafiken sind urheberrechtlich geschützt: Ausgabe nur in einen
//! git-ignorierten Ordner, Nutzung nur privat.
//!
//! Aufruf: tw-assets <assets.toml>

use image::imageops::FilterType;
use image::GenericImageView;
use serde::Deserialize;
use std::collections::BTreeMap;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::process::ExitCode;

#[derive(Deserialize)]
struct Config {
    firmware: String,
    out_res: String,
    out_assets: String,
    out_kotlin: String,
    #[serde(default)]
    icon: Vec<Asset>,
    #[serde(default)]
    drawable: Vec<Asset>,
    #[serde(default)]
    wallpaper: Vec<Asset>,
    #[serde(default)]
    font: Vec<Asset>,
    #[serde(default)]
    edit: Vec<Edit>,
    #[serde(default)]
    map: IconMap,
}

/// Bearbeitetes Symbol: Grundbild (oder leere Fläche) + Schritte (kopieren, löschen, Text).
#[derive(Deserialize, Clone)]
struct Edit {
    key: String,
    #[serde(default)]
    base: Option<String>,
    #[serde(default)]
    size: Option<[u32; 2]>,
    #[serde(default)]
    density: Option<String>,
    #[serde(default)]
    op: Vec<EditOp>,
}

#[derive(Deserialize, Clone)]
#[serde(tag = "kind", rename_all = "snake_case")]
enum EditOp {
    /// Rechteck [x0, y0, x1, y1) transparent machen
    Clear { rect: [u32; 4] },
    /// Rechteck aus `src` (Firmware-Pfad oder `@key` einer früheren Bearbeitung) nach `to` kopieren
    Copy { src: String, rect: [u32; 4], to: [u32; 2] },
    /// Text mit TTF-Schrift so rastern, dass die Glyphenhöhe das Rechteck füllt (weiß, kantengeglättet)
    Text {
        text: String,
        font: String,
        rect: [u32; 4],
        #[serde(default = "white")]
        color: [u8; 3],
    },
}

fn white() -> [u8; 3] {
    [255, 255, 255]
}

#[derive(Deserialize, Clone)]
struct Asset {
    /// Schlüssel bzw. Ressourcenname
    key: String,
    /// Pfad relativ zur Firmware (darf ein `*` je Pfadsegment enthalten)
    #[serde(default)]
    src: Option<String>,
    /// alternativ: APK relativ zur Firmware + Eintrag darin
    #[serde(default)]
    apk: Option<String>,
    #[serde(default)]
    entry: Option<String>,
    /// Dichte der Quelle: mdpi, hdpi, xhdpi (Standard), xxhdpi, nodpi
    #[serde(default)]
    density: Option<String>,
    /// Anzeigename (Hintergründe)
    #[serde(default)]
    label: Option<String>,
}

#[derive(Deserialize, Default, serde::Serialize)]
struct IconMap {
    #[serde(default)]
    packages: BTreeMap<String, String>,
    #[serde(default)]
    components: BTreeMap<String, String>,
    #[serde(default)]
    roles: BTreeMap<String, String>,
    #[serde(default)]
    labels: BTreeMap<String, String>,
}

fn density_factor(d: &str) -> Option<f32> {
    match d {
        "mdpi" => Some(1.0),
        "hdpi" => Some(1.5),
        "xhdpi" => Some(2.0),
        "xxhdpi" => Some(3.0),
        "xxxhdpi" => Some(4.0),
        _ => None,
    }
}

fn valid_res_name(n: &str) -> bool {
    !n.is_empty()
        && n.chars().next().is_some_and(|c| c.is_ascii_lowercase())
        && n.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_')
}

/// Einfacher Glob: `*` innerhalb eines Pfadsegments, erster Treffer (sortiert).
fn resolve_glob(base: &Path, pattern: &str) -> Option<PathBuf> {
    let mut cur = vec![base.to_path_buf()];
    for seg in pattern.split('/') {
        let mut next = Vec::new();
        for dir in &cur {
            if !seg.contains('*') {
                let p = dir.join(seg);
                if p.exists() {
                    next.push(p);
                }
                continue;
            }
            let (pre, post) = seg.split_once('*').unwrap();
            if let Ok(rd) = fs::read_dir(dir) {
                let mut names: Vec<String> = rd
                    .filter_map(|e| e.ok())
                    .map(|e| e.file_name().to_string_lossy().into_owned())
                    .filter(|n| n.starts_with(pre) && n.ends_with(post) && n.len() >= pre.len() + post.len())
                    .collect();
                names.sort();
                next.extend(names.into_iter().map(|n| dir.join(n)));
            }
        }
        cur = next;
        if cur.is_empty() {
            return None;
        }
    }
    cur.into_iter().next()
}

fn load(fw: &Path, a: &Asset) -> Result<(Vec<u8>, String), String> {
    if let Some(src) = &a.src {
        let p = resolve_glob(fw, src).ok_or_else(|| format!("nicht gefunden: {src}"))?;
        let bytes = fs::read(&p).map_err(|e| format!("{}: {e}", p.display()))?;
        return Ok((bytes, p.file_name().unwrap().to_string_lossy().into_owned()));
    }
    if let (Some(apk), Some(entry)) = (&a.apk, &a.entry) {
        let p = fw.join(apk);
        let f = fs::File::open(&p).map_err(|e| format!("{}: {e}", p.display()))?;
        let mut z = zip::ZipArchive::new(f).map_err(|e| format!("{apk}: {e}"))?;
        let mut zf = z.by_name(entry).map_err(|e| format!("{apk}!{entry}: {e}"))?;
        let mut bytes = Vec::new();
        zf.read_to_end(&mut bytes).map_err(|e| e.to_string())?;
        let name = entry.rsplit('/').next().unwrap_or(entry).to_string();
        return Ok((bytes, name));
    }
    Err(format!("{}: weder src noch apk/entry", a.key))
}

fn ext_of(name: &str) -> &'static str {
    if name.ends_with(".9.png") {
        ".9.png"
    } else if name.ends_with(".png") {
        ".png"
    } else if name.ends_with(".jpg") || name.ends_with(".jpeg") {
        ".jpg"
    } else if name.ends_with(".ttf") {
        ".ttf"
    } else {
        ""
    }
}

fn write(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(d) = path.parent() {
        fs::create_dir_all(d).map_err(|e| format!("{}: {e}", d.display()))?;
    }
    fs::write(path, bytes).map_err(|e| format!("{}: {e}", path.display()))
}

fn run(cfg_path: &Path) -> Result<(), String> {
    let base = cfg_path.parent().unwrap_or(Path::new("."));
    let text = fs::read_to_string(cfg_path).map_err(|e| format!("{}: {e}", cfg_path.display()))?;
    let cfg: Config = toml::from_str(&text).map_err(|e| format!("assets.toml: {e}"))?;
    let fw = base.join(&cfg.firmware);
    if !fw.is_dir() {
        return Err(format!("Firmware-Ordner fehlt: {}", fw.display()));
    }
    let out_res = base.join(&cfg.out_res);
    let out_assets = base.join(&cfg.out_assets);
    let out_kotlin = base.join(&cfg.out_kotlin);
    // generierte Ordner vollständig neu aufbauen
    for d in [&out_res, &out_assets] {
        if d.exists() {
            fs::remove_dir_all(d).map_err(|e| format!("{}: {e}", d.display()))?;
        }
    }

    let mut errors = Vec::new();
    let mut icon_keys = Vec::new();

    for a in &cfg.icon {
        if !valid_res_name(&a.key) {
            errors.push(format!("ungültiger Schlüssel: {}", a.key));
            continue;
        }
        let res = (|| -> Result<(), String> {
            let (bytes, _) = load(&fw, a)?;
            let img = image::load_from_memory(&bytes).map_err(|e| format!("{}: {e}", a.key))?;
            let d = a.density.clone().unwrap_or_else(|| "xhdpi".into());
            let f = density_factor(&d).ok_or_else(|| format!("{}: Dichte {d}", a.key))?;
            let name = format!("tw_ic_{}.png", a.key);
            write(&out_res.join(format!("drawable-{d}")).join(&name), &bytes)?;
            if f < 3.0 {
                // Lanczos3 auf xxhdpi (Pixel 9 Pro XL) hochrechnen: schärfer als Androids bilineare Skalierung
                let (w, h) = img.dimensions();
                let k = 3.0 / f;
                let up = img.resize_exact(
                    ((w as f32) * k).round() as u32,
                    ((h as f32) * k).round() as u32,
                    FilterType::Lanczos3,
                );
                let p = out_res.join("drawable-xxhdpi").join(&name);
                if let Some(dir) = p.parent() {
                    fs::create_dir_all(dir).map_err(|e| e.to_string())?;
                }
                up.save(&p).map_err(|e| format!("{}: {e}", p.display()))?;
            }
            Ok(())
        })();
        match res {
            Ok(()) => icon_keys.push(a.key.clone()),
            Err(e) => errors.push(format!("Symbol {}: {e}", a.key)),
        }
    }

    let mut drawables = 0;
    for a in &cfg.drawable {
        if !valid_res_name(&a.key) {
            errors.push(format!("ungültiger Name: {}", a.key));
            continue;
        }
        match load(&fw, a) {
            Ok((bytes, name)) => {
                let d = a.density.clone().unwrap_or_else(|| "xhdpi".into());
                let ext = ext_of(&name);
                if ext.is_empty() || ext == ".ttf" {
                    errors.push(format!("{}: unbekanntes Format {name}", a.key));
                    continue;
                }
                match write(&out_res.join(format!("drawable-{d}")).join(format!("{}{ext}", a.key)), &bytes) {
                    Ok(()) => drawables += 1,
                    Err(e) => errors.push(e),
                }
            }
            Err(e) => errors.push(format!("Grafik {}: {e}", a.key)),
        }
    }

    let mut wallpapers = Vec::new();
    for a in &cfg.wallpaper {
        if !valid_res_name(&a.key) {
            errors.push(format!("ungültiger Name: {}", a.key));
            continue;
        }
        let res = (|| -> Result<(), String> {
            let (bytes, name) = load(&fw, a)?;
            let ext = ext_of(&name);
            let img = image::load_from_memory(&bytes).map_err(|e| format!("{}: {e}", a.key))?;
            write(&out_res.join("drawable-nodpi").join(format!("tw_wp_{}{ext}", a.key)), &bytes)?;
            let (w, h) = img.dimensions();
            let tw = 270u32;
            let th = ((h as f32) * tw as f32 / w as f32).round().max(1.0) as u32;
            let thumb = img.resize_exact(tw, th, FilterType::Lanczos3).to_rgb8();
            let p = out_res.join("drawable-nodpi").join(format!("tw_wp_{}_thumb.jpg", a.key));
            thumb.save(&p).map_err(|e| format!("{}: {e}", p.display()))?;
            Ok(())
        })();
        match res {
            Ok(()) => wallpapers.push((a.key.clone(), a.label.clone().unwrap_or_else(|| a.key.clone()))),
            Err(e) => errors.push(format!("Hintergrund {}: {e}", a.key)),
        }
    }

    let mut fonts = 0;
    for a in &cfg.font {
        match load(&fw, a) {
            Ok((bytes, _)) => match write(&out_res.join("font").join(format!("tw_{}.ttf", a.key)), &bytes) {
                Ok(()) => fonts += 1,
                Err(e) => errors.push(e),
            },
            Err(e) => errors.push(format!("Schrift {}: {e}", a.key)),
        }
    }

    let mut edited: std::collections::HashMap<String, image::RgbaImage> = std::collections::HashMap::new();
    for e in &cfg.edit {
        if !valid_res_name(&e.key) {
            errors.push(format!("ungültiger Name: {}", e.key));
            continue;
        }
        match apply_edit(&fw, e, &edited) {
            Ok(img) => {
                let d = e.density.clone().unwrap_or_else(|| "xhdpi".into());
                let p = out_res.join(format!("drawable-{d}")).join(format!("{}.png", e.key));
                if let Some(dir) = p.parent() {
                    let _ = fs::create_dir_all(dir);
                }
                match img.save(&p) {
                    Ok(()) => {
                        edited.insert(e.key.clone(), img);
                    }
                    Err(err) => errors.push(format!("{}: {err}", p.display())),
                }
            }
            Err(err) => errors.push(format!("Bearbeitung {}: {err}", e.key)),
        }
    }

    // Symbolzuordnung prüfen: jedes Ziel muss ein extrahiertes Symbol sein
    for (kind, m) in [
        ("packages", &cfg.map.packages),
        ("components", &cfg.map.components),
        ("roles", &cfg.map.roles),
        ("labels", &cfg.map.labels),
    ] {
        for (k, v) in m {
            if !icon_keys.contains(v) {
                errors.push(format!("map.{kind}.{k} -> unbekanntes Symbol {v}"));
            }
        }
    }
    let mut map = serde_json::to_value(&cfg.map).map_err(|e| e.to_string())?;
    if let Some(labels) = map.get_mut("labels").and_then(|l| l.as_object_mut()) {
        let lowered: serde_json::Map<String, serde_json::Value> =
            labels.iter().map(|(k, v)| (k.to_lowercase(), v.clone())).collect();
        *labels = lowered;
    }
    write(
        &out_assets.join("icon_map.json"),
        serde_json::to_string_pretty(&map).map_err(|e| e.to_string())?.as_bytes(),
    )?;

    let mut kt = String::new();
    kt.push_str("// Generiert von tools/tw-assets – nicht von Hand ändern.\n");
    kt.push_str("package de.oxa.touchwiz.theme\n\nimport de.oxa.touchwiz.R\n\n");
    kt.push_str("data class TwWallpaper(val key: String, val label: String, val res: Int, val thumb: Int)\n\n");
    kt.push_str("object TwAssets {\n    val icons: Map<String, Int> = mapOf(\n");
    for k in &icon_keys {
        kt.push_str(&format!("        \"{k}\" to R.drawable.tw_ic_{k},\n"));
    }
    kt.push_str("    )\n\n    val wallpapers: List<TwWallpaper> = listOf(\n");
    for (k, label) in &wallpapers {
        kt.push_str(&format!(
            "        TwWallpaper(\"{k}\", \"{}\", R.drawable.tw_wp_{k}, R.drawable.tw_wp_{k}_thumb),\n",
            label.replace('"', "\\\"")
        ));
    }
    kt.push_str("    )\n}\n");
    write(&out_kotlin, kt.as_bytes())?;

    println!(
        "tw-assets: {} Symbole, {} Grafiken, {} bearbeitet, {} Hintergründe, {} Schriften, Zuordnung: {} Pakete / {} Rollen / {} Namen",
        icon_keys.len(),
        drawables,
        edited.len(),
        wallpapers.len(),
        fonts,
        cfg.map.packages.len(),
        cfg.map.roles.len(),
        cfg.map.labels.len()
    );
    if errors.is_empty() {
        Ok(())
    } else {
        Err(errors.join("\n"))
    }
}

fn load_png(fw: &Path, src: &str, edited: &std::collections::HashMap<String, image::RgbaImage>) -> Result<image::RgbaImage, String> {
    if let Some(k) = src.strip_prefix('@') {
        return edited.get(k).cloned().ok_or_else(|| format!("@{k} noch nicht erzeugt"));
    }
    let p = resolve_glob(fw, src).ok_or_else(|| format!("nicht gefunden: {src}"))?;
    Ok(image::open(&p).map_err(|e| format!("{}: {e}", p.display()))?.to_rgba8())
}

fn check_rect(r: [u32; 4], w: u32, h: u32) -> Result<(), String> {
    if r[0] >= r[2] || r[1] >= r[3] || r[2] > w || r[3] > h {
        return Err(format!("Rechteck {r:?} passt nicht in {w}x{h}"));
    }
    Ok(())
}

/// Führt eine Symbolbearbeitung aus (Rust-Pendant zu Hand-Retusche im Bildprogramm).
fn apply_edit(
    fw: &Path,
    e: &Edit,
    edited: &std::collections::HashMap<String, image::RgbaImage>,
) -> Result<image::RgbaImage, String> {
    let mut img = match (&e.base, e.size) {
        (Some(b), _) => load_png(fw, b, edited)?,
        (None, Some([w, h])) => image::RgbaImage::new(w, h),
        _ => return Err("base oder size fehlt".into()),
    };
    let (w, h) = img.dimensions();
    for op in &e.op {
        match op {
            EditOp::Clear { rect } => {
                check_rect(*rect, w, h)?;
                for y in rect[1]..rect[3] {
                    for x in rect[0]..rect[2] {
                        img.put_pixel(x, y, image::Rgba([0, 0, 0, 0]));
                    }
                }
            }
            EditOp::Copy { src, rect, to } => {
                let s = load_png(fw, src, edited)?;
                check_rect(*rect, s.width(), s.height())?;
                for y in rect[1]..rect[3] {
                    for x in rect[0]..rect[2] {
                        let (tx, ty) = (to[0] + x - rect[0], to[1] + y - rect[1]);
                        if tx < w && ty < h {
                            let p = *s.get_pixel(x, y);
                            if p[3] > 0 {
                                img.put_pixel(tx, ty, p);
                            }
                        }
                    }
                }
            }
            EditOp::Text { text, font, rect, color } => {
                check_rect(*rect, w, h)?;
                let bytes = fs::read(resolve_glob(fw, font).ok_or_else(|| format!("Schrift fehlt: {font}"))?)
                    .map_err(|e| e.to_string())?;
                let f = ab_glyph::FontVec::try_from_vec(bytes).map_err(|_| "Schrift unlesbar".to_string())?;
                draw_text_fit(&mut img, &f, text, *rect, *color)?;
            }
        }
    }
    Ok(img)
}

/// Rastert `text` so, dass die Glyphen genau die Höhe des Rechtecks haben (horizontal zentriert).
fn draw_text_fit(img: &mut image::RgbaImage, f: &ab_glyph::FontVec, text: &str, r: [u32; 4], color: [u8; 3]) -> Result<(), String> {
    use ab_glyph::{point, Font, PxScale, ScaleFont};
    let target_h = (r[3] - r[1]) as f32;
    let layout = |scale: PxScale| -> Vec<ab_glyph::OutlinedGlyph> {
        let sf = f.as_scaled(scale);
        let mut x = 0.0f32;
        let mut out = Vec::new();
        for ch in text.chars() {
            let id = f.glyph_id(ch);
            let g = id.with_scale_and_position(scale, point(x, sf.ascent()));
            x += sf.h_advance(id);
            if let Some(o) = f.outline_glyph(g) {
                out.push(o);
            }
        }
        out
    };
    let bounds = |gs: &[ab_glyph::OutlinedGlyph]| {
        let (mut x0, mut y0, mut x1, mut y1) = (f32::MAX, f32::MAX, f32::MIN, f32::MIN);
        for g in gs {
            let b = g.px_bounds();
            x0 = x0.min(b.min.x);
            y0 = y0.min(b.min.y);
            x1 = x1.max(b.max.x);
            y1 = y1.max(b.max.y);
        }
        (x0, y0, x1, y1)
    };
    // Maßstab iterativ an die Zielhöhe anpassen (px_bounds sind ganzzahlig gerundet)
    let mut scale = PxScale::from(target_h * 1.4);
    for _ in 0..6 {
        let gs = layout(scale);
        if gs.is_empty() {
            return Err(format!("keine Glyphen für {text:?}"));
        }
        let (_, y0, _, y1) = bounds(&gs);
        let k = target_h / (y1 - y0).max(1.0);
        scale = PxScale::from(scale.x * k);
    }
    let gs = layout(scale);
    let (x0, y0, x1, _) = bounds(&gs);
    let dx = r[0] as f32 + ((r[2] - r[0]) as f32 - (x1 - x0)) / 2.0 - x0;
    let dy = r[1] as f32 - y0;
    for g in &gs {
        let b = g.px_bounds();
        g.draw(|gx, gy, c| {
            let x = (b.min.x + dx).round() as i64 + gx as i64;
            let y = (b.min.y + dy).round() as i64 + gy as i64;
            if x < 0 || y < 0 || x >= img.width() as i64 || y >= img.height() as i64 {
                return;
            }
            let a = (c.clamp(0.0, 1.0) * 255.0).round() as u8;
            let p = img.get_pixel_mut(x as u32, y as u32);
            if a > p[3] {
                *p = image::Rgba([color[0], color[1], color[2], a]);
            }
        });
    }
    Ok(())
}

fn main() -> ExitCode {
    let Some(arg) = std::env::args().nth(1) else {
        eprintln!("Aufruf: tw-assets <assets.toml>");
        return ExitCode::from(2);
    };
    match run(Path::new(&arg)) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("FEHLER:\n{e}");
            ExitCode::FAILURE
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn res_names() {
        assert!(valid_res_name("tw_ic_phone"));
        assert!(!valid_res_name("Phone"));
        assert!(!valid_res_name("9patch"));
        assert!(!valid_res_name("a-b"));
    }

    #[test]
    fn extensions() {
        assert_eq!(ext_of("x.9.png"), ".9.png");
        assert_eq!(ext_of("x.png"), ".png");
        assert_eq!(ext_of("x.jpg"), ".jpg");
        assert_eq!(ext_of("x.webp"), "");
    }

    #[test]
    fn edit_clear_copy_and_rect_check() {
        let dir = std::env::temp_dir().join(format!("twa-e-{}", std::process::id()));
        let _ = fs::create_dir_all(&dir);
        let mut src = image::RgbaImage::new(4, 4);
        src.put_pixel(1, 1, image::Rgba([255, 255, 255, 255]));
        src.save(dir.join("a.png")).unwrap();
        let e = Edit {
            key: "x".into(),
            base: None,
            size: Some([6, 6]),
            density: None,
            op: vec![
                EditOp::Copy { src: "a.png".into(), rect: [0, 0, 3, 3], to: [2, 2] },
                EditOp::Clear { rect: [0, 0, 2, 2] },
            ],
        };
        let img = apply_edit(&dir, &e, &Default::default()).unwrap();
        assert_eq!(img.get_pixel(3, 3)[3], 255);
        assert_eq!(img.get_pixel(1, 1)[3], 0);
        assert!(check_rect([3, 0, 2, 1], 6, 6).is_err());
        assert!(check_rect([0, 0, 7, 1], 6, 6).is_err());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn glob_picks_first_sorted_match() {
        let dir = std::env::temp_dir().join(format!("twa-{}", std::process::id()));
        let _ = fs::create_dir_all(dir.join("res/drawable-b"));
        let _ = fs::create_dir_all(dir.join("res/drawable-a"));
        fs::write(dir.join("res/drawable-b/i.png"), b"b").unwrap();
        fs::write(dir.join("res/drawable-a/i.png"), b"a").unwrap();
        let p = resolve_glob(&dir, "res/drawable-*/i.png").unwrap();
        assert!(p.ends_with("drawable-a/i.png"));
        assert!(resolve_glob(&dir, "res/nope-*/i.png").is_none());
        let _ = fs::remove_dir_all(&dir);
    }
}
