//! Symbolzuordnung: installierte App -> S3-Symbolschlüssel.
//!
//! Reihenfolge: exakte Komponente, Paket, Rollen (Standard-App für Telefon, SMS,
//! Browser, Kamera …) in der von der Oberfläche gelieferten Reihenfolge, zuletzt
//! der App-Name (ohne Groß-/Kleinschreibung, z. B. „Galerie“, „Diktiergerät“).

use serde::Deserialize;
use std::collections::HashMap;

#[derive(Debug, Clone, Default, Deserialize)]
pub struct IconMap {
    #[serde(default)]
    pub components: HashMap<String, String>,
    #[serde(default)]
    pub packages: HashMap<String, String>,
    #[serde(default)]
    pub roles: HashMap<String, String>,
    #[serde(default)]
    pub labels: HashMap<String, String>,
}

impl IconMap {
    pub fn from_json(s: &str) -> Result<IconMap, String> {
        let mut m: IconMap = serde_json::from_str(s).map_err(|e| e.to_string())?;
        m.labels = m.labels.into_iter().map(|(k, v)| (k.trim().to_lowercase(), v)).collect();
        Ok(m)
    }

    pub fn resolve(&self, pkg: &str, cls: &str, roles: &[&str], label: &str) -> Option<&str> {
        if !cls.is_empty() {
            let full = if cls.starts_with('.') {
                format!("{pkg}/{pkg}{cls}")
            } else {
                format!("{pkg}/{cls}")
            };
            if let Some(k) = self.components.get(&full) {
                return Some(k.as_str());
            }
        }
        if let Some(k) = self.packages.get(pkg) {
            return Some(k.as_str());
        }
        if let Some(k) = roles
            .iter()
            .map(|r| r.trim())
            .filter(|r| !r.is_empty())
            .find_map(|r| self.roles.get(r))
        {
            return Some(k.as_str());
        }
        let l = label.trim().to_lowercase();
        if l.is_empty() {
            return None;
        }
        self.labels.get(&l).map(|k| k.as_str())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolution_order() {
        let m = IconMap::from_json(
            r#"{"components":{"com.android.contacts/com.android.contacts.activities.PeopleActivity":"contacts"},
                "packages":{"com.android.dialer":"phone","com.android.contacts":"contacts"},
                "roles":{"browser":"internet","sms":"messaging"},
                "labels":{"Galerie":"gallery"}}"#,
        )
        .unwrap();
        assert_eq!(m.resolve("com.android.dialer", "x.Y", &[], ""), Some("phone"));
        assert_eq!(m.resolve("org.mozilla.fennec", "a.B", &["browser"], "Firefox"), Some("internet"));
        assert_eq!(m.resolve("org.x", "a.B", &["", "sms", "browser"], ""), Some("messaging"));
        assert_eq!(m.resolve("app.x.gallery", "a.B", &[], "  galerie "), Some("gallery"));
        assert_eq!(m.resolve("org.unknown", "a.B", &[], "Irgendwas"), None);
        // Paket hat Vorrang vor dem Namen
        assert_eq!(m.resolve("com.android.dialer", "x", &[], "Galerie"), Some("phone"));
    }
}
