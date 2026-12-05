//! Viewport frames from the engine's CPU compositor.
//!
//! `photocraft_compose::render_reduced_rect` composites the requested document area (every layer,
//! mask, adjustment layer, layer style and blend mode, exactly as export does) and area-averages
//! it down to the output size, streaming in bands so no full-resolution composite of the whole
//! document is held. The result is straight-alpha; it is flattened here over a checkerboard so
//! the Android side receives opaque RGBA that can go straight into an `ARGB_8888` bitmap
//! (opaque pixels are identical premultiplied or not).

use photocraft_engine::doc::Document;
use photocraft_geom::Rect;

/// Largest frame side the bridge renders in one call (memory guard for low-end devices).
pub const MAX_FRAME_SIDE: u32 = 4096;

/// An opaque RGBA frame.
pub struct Frame {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

/// Composite `src` (x0, y0, x1, y1 in document pixels) into at most `out_w`×`out_h` pixels.
/// Upscaling never happens here: when the area is smaller than the output (zoomed past 100 %),
/// the frame has the area's size and the caller scales it on the GPU.
pub fn render_view(doc: &Document, src: [i32; 4], out_w: u32, out_h: u32, checker: u32) -> Result<Frame, String> {
    let [x0, y0, x1, y1] = src;
    if x1 <= x0 || y1 <= y0 {
        return Err("empty render area".into());
    }
    if out_w == 0 || out_h == 0 || out_w > MAX_FRAME_SIDE || out_h > MAX_FRAME_SIDE {
        return Err(format!("frame size {out_w}×{out_h} is outside 1..={MAX_FRAME_SIDE}"));
    }
    let rect = Rect::new(x0, y0, x1, y1);
    let area_w = u32::try_from(x1 - x0).map_err(|_| "render area too wide")?;
    let area_h = u32::try_from(y1 - y0).map_err(|_| "render area too tall")?;
    // Keep the aspect ratio of the area inside the requested box, never enlarging.
    let scale = (out_w as f64 / area_w as f64).min(out_h as f64 / area_h as f64).min(1.0);
    let w = ((area_w as f64 * scale).round() as u32).clamp(1, out_w);
    let h = ((area_h as f64 * scale).round() as u32).clamp(1, out_h);
    let buf = photocraft_compose::render_reduced_rect(doc, rect, w, h);
    let bw = buf.rect.width();
    let bh = buf.rect.height();
    let cell = checker.max(1);
    let mut pixels = vec![0u8; bw as usize * bh as usize * 4];
    for (i, (out, px)) in pixels.chunks_exact_mut(4).zip(buf.px.iter()).enumerate() {
        let x = (i as u32) % bw.max(1);
        let y = (i as u32) / bw.max(1);
        let light = ((x / cell) + (y / cell)) % 2 == 0;
        let bg = if light { 1.0f32 } else { 0.8f32 };
        let a = px[3].clamp(0.0, 1.0);
        for c in 0..3 {
            let v = px[c].clamp(0.0, 1.0) * a + bg * (1.0 - a);
            out[c] = (v * 255.0 + 0.5) as u8;
        }
        out[3] = 255;
    }
    Ok(Frame { width: bw, height: bh, pixels })
}
