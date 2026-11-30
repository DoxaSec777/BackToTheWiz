//! twcore – Rust-Kern des S3-TouchWiz-Launchers.
//!
//! * `profile`  – rechnet die Original-Metriken des Galaxy S3 (SecLauncher2, sw359dp-xhdpi)
//!                auf beliebige Bildschirme um.
//! * `model`    – Startbildschirm-Modell (Seiten, Raster, Dock, Ordner), Persistenz als JSON.
//! * `iconmap`  – Zuordnung installierter Apps zu S3-Symbolen.
//! * `shadow`   – Symbolschatten (Ersatz für Samsungs native ShadowGen-Bibliothek).
//! * `weather`  – Auswertung der Wetterdaten für die S3-Wetteruhr.
//! * `span`     – Zellenbedarf von Widgets.
//! * `jni_api`  – JNI-Schnittstelle für die Kotlin-Oberfläche.

pub mod iconmap;
pub mod jni_api;
pub mod model;
pub mod profile;
pub mod shadow;
pub mod span;
pub mod weather;
pub mod windy;

pub const VERSION: &str = env!("CARGO_PKG_VERSION");
