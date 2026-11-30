//! Zellenbedarf von Widgets: wie viele Zellen braucht eine Mindestgröße (dp)?

/// Kleinste Zellenzahl n mit n*cell + (n-1)*gap >= size, begrenzt auf 1..=max.
pub fn cells_for(size_dp: f32, cell_dp: f32, gap_dp: f32, max: u32) -> u32 {
    let max = max.max(1);
    if !(size_dp.is_finite() && cell_dp > 0.0) || size_dp <= 0.0 {
        return 1;
    }
    let pitch = cell_dp + gap_dp.max(0.0);
    // kleine Toleranz: Anbieter runden ihre Mindestgrößen gern knapp über das Raster
    let n = ((size_dp + gap_dp.max(0.0) - 0.5) / pitch).ceil();
    (n.max(1.0) as u32).min(max)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spans() {
        assert_eq!(cells_for(40.0, 80.0, 10.0, 4), 1);
        assert_eq!(cells_for(80.0, 80.0, 10.0, 4), 1);
        assert_eq!(cells_for(110.0, 80.0, 10.0, 4), 2);
        assert_eq!(cells_for(250.0, 80.0, 10.0, 4), 3);
        assert_eq!(cells_for(2000.0, 80.0, 10.0, 4), 4);
        assert_eq!(cells_for(0.0, 80.0, 10.0, 4), 1);
        assert_eq!(cells_for(f32::NAN, 80.0, 10.0, 4), 1);
    }
}
