//! Symbolschatten für App-Symbole.
//!
//! TouchWiz 4.3 erzeugte Symbolschatten mit einer nativen Bibliothek (ShadowGen).
//! Hier: Alphamaske verschieben, per dreifachem Box-Blur (≈ Gauß) weichzeichnen,
//! schwarz einfärben und das Original darüberlegen. Pixel sind nicht-vormultiplizierte
//! ARGB-Werte (Format von `Bitmap.getPixels`).

/// Erzeugt ein neues Bild der Größe (w + 2*pad) x (h + 2*pad).
pub fn drop_shadow(src: &[u32], w: usize, h: usize, pad: usize, radius: f32, dy: f32, alpha: u8) -> Vec<u32> {
    let ow = w + 2 * pad;
    let oh = h + 2 * pad;
    let mut out = vec![0u32; ow * oh];
    if w == 0 || h == 0 || src.len() < w * h {
        return out;
    }

    // 1) Alphamaske, um dy nach unten versetzt
    let shift = dy.round() as isize;
    let mut mask = vec![0f32; ow * oh];
    for y in 0..h {
        let ty = y as isize + pad as isize + shift;
        if ty < 0 || ty >= oh as isize {
            continue;
        }
        for x in 0..w {
            let a = (src[y * w + x] >> 24) as f32 / 255.0;
            mask[ty as usize * ow + x + pad] = a;
        }
    }

    // 2) Gauß-Näherung: drei Box-Blur-Durchgänge horizontal + vertikal
    let sigma = (radius / 2.0).max(0.0);
    if sigma > 0.1 {
        let boxes = boxes_for_gauss(sigma, 3);
        let mut tmp = vec![0f32; ow * oh];
        for r in boxes {
            box_blur_h(&mask, &mut tmp, ow, oh, r);
            box_blur_v(&tmp, &mut mask, ow, oh, r);
        }
    }

    // 3) Schatten (schwarz) + Original (src-over)
    let sa = alpha as f32 / 255.0;
    for y in 0..oh {
        for x in 0..ow {
            let ab = (mask[y * ow + x] * sa).clamp(0.0, 1.0);
            let (sx, sy) = (x as isize - pad as isize, y as isize - pad as isize);
            let s = if sx >= 0 && sy >= 0 && (sx as usize) < w && (sy as usize) < h {
                src[sy as usize * w + sx as usize]
            } else {
                0
            };
            let as_ = (s >> 24) as f32 / 255.0;
            let ao = as_ + ab * (1.0 - as_);
            if ao <= 0.0 {
                out[y * ow + x] = 0;
                continue;
            }
            // Schattenfarbe ist Schwarz: c_o = c_s * a_s / a_o
            let k = as_ / ao;
            let r = (((s >> 16) & 0xff) as f32 * k).round() as u32;
            let g = (((s >> 8) & 0xff) as f32 * k).round() as u32;
            let b = ((s & 0xff) as f32 * k).round() as u32;
            let a = (ao * 255.0).round() as u32;
            out[y * ow + x] = (a.min(255) << 24) | (r.min(255) << 16) | (g.min(255) << 8) | b.min(255);
        }
    }
    out
}

fn boxes_for_gauss(sigma: f32, n: usize) -> Vec<usize> {
    let w_ideal = ((12.0 * sigma * sigma / n as f32) + 1.0).sqrt();
    let mut wl = w_ideal.floor() as i32;
    if wl % 2 == 0 {
        wl -= 1;
    }
    let wu = wl + 2;
    let m_ideal = (12.0 * sigma * sigma
        - (n as i32 * wl * wl) as f32
        - (4 * n as i32 * wl) as f32
        - (3 * n as i32) as f32)
        / (-4 * wl - 4) as f32;
    let m = m_ideal.round() as i32;
    (0..n as i32)
        .map(|i| (((if i < m { wl } else { wu }) - 1) / 2).max(0) as usize)
        .collect()
}

fn box_blur_h(src: &[f32], dst: &mut [f32], w: usize, h: usize, r: usize) {
    if r == 0 {
        dst.copy_from_slice(src);
        return;
    }
    let norm = 1.0 / (2 * r + 1) as f32;
    for y in 0..h {
        let row = &src[y * w..(y + 1) * w];
        let mut acc = 0f32;
        for i in 0..=r.min(w - 1) {
            acc += row[i];
        }
        for x in 0..w {
            dst[y * w + x] = acc * norm;
            let add = x + r + 1;
            if add < w {
                acc += row[add];
            }
            if x >= r {
                acc -= row[x - r];
            }
        }
    }
}

fn box_blur_v(src: &[f32], dst: &mut [f32], w: usize, h: usize, r: usize) {
    if r == 0 {
        dst.copy_from_slice(src);
        return;
    }
    let norm = 1.0 / (2 * r + 1) as f32;
    for x in 0..w {
        let mut acc = 0f32;
        for i in 0..=r.min(h - 1) {
            acc += src[i * w + x];
        }
        for y in 0..h {
            dst[y * w + x] = acc * norm;
            let add = y + r + 1;
            if add < h {
                acc += src[add * w + x];
            }
            if y >= r {
                acc -= src[(y - r) * w + x];
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opaque_pixel_is_preserved_and_shadow_appears_below() {
        let w = 8;
        let h = 8;
        let src = vec![0xff3366ccu32; w * h];
        let pad = 6;
        let out = drop_shadow(&src, w, h, pad, 4.0, 3.0, 128);
        let ow = w + 2 * pad;
        // Mitte des Symbols unverändert
        assert_eq!(out[(pad + 4) * ow + pad + 4], 0xff3366cc);
        // unter dem Symbol: halbtransparenter schwarzer Schatten
        let below = out[(pad + h + 1) * ow + pad + 4];
        let a = below >> 24;
        assert!(a > 10 && a < 140, "alpha {a}");
        assert_eq!(below & 0x00ffffff, 0);
        // über dem Symbol deutlich schwächer als darunter
        let above = out[(pad - 2) * ow + pad + 4] >> 24;
        assert!(above < a);
    }

    #[test]
    fn empty_input_is_safe() {
        assert_eq!(drop_shadow(&[], 0, 0, 2, 3.0, 1.0, 100).len(), 16);
    }
}
