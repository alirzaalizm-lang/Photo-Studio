//! Graphix Studio's bridge to the PhotoCraft engine.
//!
//! Everything the Android app does to a document goes through [`Bridge::run`], which forwards a
//! command id and JSON parameters to `photocraft_engine::Session::execute` — the same registry the
//! desktop app's menus, the CLI and the MCP server use. The bridge adds no editing logic of its
//! own: it owns one engine session, renders viewport frames with the engine's CPU compositor
//! (`photocraft_compose`), and wraps results in a small JSON envelope for Kotlin.
//!
//! The JNI surface lives in `jni_exports.rs`, the only module allowed to use `unsafe` (for the
//! `#[unsafe(no_mangle)]` export attribute). This module is safe Rust and is unit-tested on the
//! host.

use std::sync::{Mutex, MutexGuard, OnceLock};

use photocraft_engine::Session;
use serde_json::{Value, json};

mod jni_exports;
pub mod render;

/// Version of this bridge (not of the engine), reported by [`Bridge::info`].
pub const BRIDGE_VERSION: &str = env!("CARGO_PKG_VERSION");

/// One engine session plus reusable scratch memory for frames.
pub struct Bridge {
    session: Session,
    /// Reused RGBA output buffer, so steady-state rendering does not allocate a frame per call.
    frame: Vec<i8>,
}

static BRIDGE: OnceLock<Mutex<Bridge>> = OnceLock::new();

/// The process-wide bridge. A panic inside a previous call poisons the mutex; the session is
/// still structurally valid (the engine's commands are transactional), so the guard is recovered
/// instead of making every later call fail.
pub fn bridge() -> MutexGuard<'static, Bridge> {
    BRIDGE.get_or_init(|| Mutex::new(Bridge::new())).lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

/// Successful envelope.
fn ok(result: Value, b: &Bridge) -> String {
    json!({"ok": true, "result": result, "revision": b.revision(), "documents": b.session.documents().len()}).to_string()
}

/// [`ok`] for the JNI module.
pub(crate) fn ok_pub(result: Value, b: &Bridge) -> String {
    ok(result, b)
}

/// Error envelope.
pub fn err(message: impl std::fmt::Display) -> String {
    json!({"ok": false, "error": message.to_string()}).to_string()
}

impl Default for Bridge {
    fn default() -> Self {
        Self::new()
    }
}

impl Bridge {
    /// A bridge with a fresh session (every engine command installed).
    pub fn new() -> Self {
        Self { session: Session::new(), frame: Vec::new() }
    }

    /// Bridge and engine facts for the About screen and diagnostics.
    pub fn info(&self) -> String {
        let commands = photocraft_engine::command_specs().len();
        let ram = photocraft_engine::memory::physical_memory();
        ok(json!({"bridge": BRIDGE_VERSION, "commands": commands, "physicalMemory": ram, "engine": "PhotoCraft"}), self)
    }

    /// Apply background jobs that finished since the last call (filters started as jobs etc.).
    fn sync_jobs(&mut self) {
        let _ = self.session.poll_jobs();
    }

    /// Run engine command `id` with `params` (a JSON object as text).
    pub fn run(&mut self, id: &str, params: &str) -> String {
        let params: Value = if params.trim().is_empty() {
            json!({})
        } else {
            match serde_json::from_str(params) {
                Ok(v) => v,
                Err(e) => return err(format!("invalid JSON parameters for `{id}`: {e}")),
            }
        };
        self.sync_jobs();
        match self.session.execute(id, params) {
            Ok(result) => {
                self.sync_jobs();
                ok(result, self)
            }
            Err(e) => err(e),
        }
    }

    /// The active document as the engine's inspector reports it (layers, history, selection …).
    pub fn inspect(&mut self) -> String {
        self.sync_jobs();
        match self.session.active() {
            Some(st) => {
                let doc = photocraft_engine::inspect::document(st);
                ok(doc, self)
            }
            None => err("no document open"),
        }
    }

    /// Open documents (names, sizes, which one is active).
    pub fn session_info(&self) -> String {
        ok(photocraft_engine::inspect::session(&self.session), self)
    }

    /// Every engine command with its label and parameter description.
    pub fn command_list(&self) -> String {
        let list: Vec<Value> = photocraft_engine::command_specs()
            .iter()
            .map(|c| {
                let disabled = self.session.disabled_reason(c.id);
                json!({"id": c.id, "label": c.label, "params": c.params, "menu": c.menu, "disabled": disabled})
            })
            .collect();
        ok(Value::Array(list), self)
    }

    /// A number that changes whenever the active document (or which document is active) changes.
    pub fn revision(&self) -> i64 {
        match (self.session.active_index(), self.session.active()) {
            (Some(i), Some(st)) => {
                let rev = i64::try_from(st.revision).unwrap_or(i64::MAX >> 8);
                (rev << 8) ^ i64::try_from(i).unwrap_or(0) ^ i64::try_from(st.doc.id.0 & 0xff).unwrap_or(0)
            }
            _ => -1,
        }
    }

    /// Width and height of the active document.
    pub fn document_size(&self) -> Option<(u32, u32)> {
        self.session.active().map(|st| (st.doc.size.width, st.doc.size.height))
    }

    /// Open the file at `path` (a copy in the app's cache made from a Storage Access Framework
    /// URI) as a new active document, the way the desktop app's File › Open and the automation
    /// layer do: `.pcraft` through `photocraft_format`, everything else (PSD/PSB, PNG, JPEG, TIFF,
    /// WebP, …) through `photocraft_io`, which streams PSD channel data from the file.
    /// `display_name` is the user-visible file name (it picks the importer and names the tab).
    /// `max_pixel_bytes` caps the decoded PSD/TIFF pixels (0 = the engine's adaptive budget); a
    /// file over the cap is refused with an error rather than exhausting memory.
    /// Registers the font file at `path` (TTF/OTF/TTC) with the engine's shared text engine for
    /// this process, so text layers and `type.fonts` can use it. Returns the families it adds.
    pub fn register_font(&mut self, path: &str) -> String {
        let bytes = match std::fs::read(path) {
            Ok(b) => b,
            Err(e) => return err(format!("{path}: {e}")),
        };
        if photocraft_text::fonts::face_count(&bytes) == 0 {
            return err("not a font file (TTF, OTF or TTC expected)");
        }
        let families = photocraft_text::shared().lock().unwrap_or_else(|e| e.into_inner()).register_font_data(bytes);
        if families.is_empty() {
            return err("the font has no usable family name");
        }
        ok(json!({ "families": families }), self)
    }

    pub fn open_file(&mut self, path: &str, display_name: &str, max_pixel_bytes: u64, approve_high_memory: bool) -> String {
        let p = std::path::Path::new(path);
        let lower = display_name.to_ascii_lowercase();
        let native = lower.ends_with(&format!(".{}", photocraft_format::EXTENSION));
        let opened = if native {
            std::fs::read(p).map_err(|e| format!("{display_name}: {e}")).and_then(|bytes| {
                photocraft_format::load_from_bytes(&bytes).map(|d| (photocraft_io::open_warnings(&d), d)).map_err(|e| e.to_string())
            })
        } else {
            let opts = photocraft_io::ImportOptions {
                psd_max_pixel_bytes: max_pixel_bytes,
                flat_max_pixel_bytes: max_pixel_bytes,
                psd_high_memory_approved: approve_high_memory,
                ..Default::default()
            };
            photocraft_io::import_file(display_name, p, &opts, &photocraft_raster::Interrupt::NONE)
                .map(|r| (r.warnings, r.document))
                .map_err(|e| e.to_string())
        };
        let (mut warnings, mut document) = match opened {
            Ok(v) => v,
            Err(e) => return err(e),
        };
        if let Some(stem) = std::path::Path::new(display_name).file_stem().and_then(|s| s.to_str()) {
            if document.name.is_empty() {
                document.name = stem.to_string();
            }
        }
        // No save path: the cache copy is not the user's file. Saving goes through a SAF URI.
        let index = self.session.add_document(document, None);
        let d = &self.session.documents()[index];
        warnings.extend(photocraft_engine::type_extra_cmds::missing_font_warnings(&d.doc));
        let result = json!({
            "index": index,
            "name": d.doc.name,
            "width": d.doc.size.width,
            "height": d.doc.size.height,
            "layers": d.doc.layer_count(),
            "warnings": warnings,
        });
        ok(result, self)
    }

    /// Make document `index` the active one.
    pub fn set_active(&mut self, index: usize) -> String {
        if self.session.set_active(index) { ok(json!({"active": index}), self) } else { err(format!("no document {index}")) }
    }

    /// Render a swatch with the engine: a temporary `w`×`h` transparent document gets a fill
    /// layer made by `command` (`layer.newFillLayer.gradient` or `layer.newFillLayer.pattern`)
    /// with `params`, is composited, and is closed again; the previously active document stays
    /// active. Pattern swatches show the engine's real seamless tiling.
    pub fn swatch(&mut self, command: &str, params: &str, w: u32, h: u32, checker: u32) -> Result<(u32, u32, &[i8]), String> {
        if !matches!(command, "layer.newFillLayer.gradient" | "layer.newFillLayer.pattern") {
            return Err(format!("`{command}` is not a fill layer command"));
        }
        let params: Value = serde_json::from_str(if params.trim().is_empty() { "{}" } else { params }).map_err(|e| e.to_string())?;
        let w = w.clamp(1, 1024);
        let h = h.clamp(1, 1024);
        let previous = self.session.active_index();
        self.session
            .execute("file.new", json!({"width": w, "height": h, "background": "transparent", "name": "graphix-swatch", "profile": "none"}))
            .map_err(|e| e.to_string())?;
        let Some(tmp) = self.session.active_index() else { return Err("swatch document did not open".into()) };
        let made = self.session.execute(command, params).map_err(|e| e.to_string());
        let frame = match (&made, self.session.active()) {
            (Ok(_), Some(st)) => render::render_view(&st.doc, [0, 0, w as i32, h as i32], w, h, checker),
            (Err(e), _) => Err(e.clone()),
            (_, None) => Err("swatch document vanished".into()),
        };
        let _ = self.session.close(tmp);
        if let Some(i) = previous {
            let last = self.session.documents().len().saturating_sub(1);
            let _ = self.session.set_active(i.min(last));
        }
        let frame = frame?;
        self.frame.clear();
        self.frame.extend(frame.pixels.iter().map(|&b| b as i8));
        Ok((frame.width, frame.height, &self.frame))
    }

    /// Close every document and hand scratch memory back to the system.
    pub fn close_all(&mut self) -> String {
        let n = self.session.documents().len();
        for i in (0..n).rev() {
            let _ = self.session.close(i);
        }
        photocraft_raster::scratch::release();
        self.frame = Vec::new();
        ok(json!({"closed": n}), self)
    }

    /// Release cached memory (called on Android `onTrimMemory`).
    pub fn trim_memory(&mut self) {
        photocraft_raster::scratch::release();
        self.frame = Vec::new();
    }

    /// Render the document area `src` (document pixels, x0 y0 x1 y1) into at most
    /// `out_w`×`out_h` RGBA pixels over a checkerboard of `checker`-pixel cells. Returns the
    /// written size and the pixels (opaque RGBA, row-major).
    pub fn render(&mut self, src: [i32; 4], out_w: u32, out_h: u32, checker: u32) -> Result<(u32, u32, &[i8]), String> {
        self.sync_jobs();
        let st = self.session.active().ok_or("no document open")?;
        let frame = render::render_view(&st.doc, src, out_w, out_h, checker)?;
        self.frame.clear();
        self.frame.extend(frame.pixels.iter().map(|&b| b as i8));
        Ok((frame.width, frame.height, &self.frame))
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn imported_fonts_become_available_to_text_layers() {
        let mut b = Bridge::new();
        let font = concat!(env!("CARGO_MANIFEST_DIR"), "/../../assets/fonts/JetBrainsMono-Regular.ttf");
        let r = parse(&b.register_font(font));
        assert_eq!(r["ok"], true, "{r}");
        let family = r["result"]["families"][0].as_str().expect("family").to_string();
        let listed = parse(&b.run("type.fonts", "{}"));
        assert!(listed.to_string().contains(&family), "{family} missing from {listed}");
        assert_eq!(parse(&b.run("file.new", r#"{"width":200,"height":60,"background":"white"}"#))["ok"], true);
        let t = parse(&b.run("type.create", &json!({"x": 5, "y": 40, "text": "Font", "size": 24, "font": family}).to_string()));
        assert_eq!(t["ok"], true, "{t}");
        // Not a font: an error envelope, no panic.
        let bad = parse(&b.register_font(concat!(env!("CARGO_MANIFEST_DIR"), "/Cargo.toml")));
        assert_eq!(bad["ok"], false);
    }

    use super::*;

    fn parse(s: &str) -> Value {
        serde_json::from_str(s).expect("bridge replies are JSON")
    }

    #[test]
    fn a_stroke_changes_the_rendered_pixels_and_undo_restores_them() {
        let mut b = Bridge::new();
        assert_eq!(parse(&b.run("file.new", r#"{"width":64,"height":64,"background":"white"}"#))["ok"], true);
        let before = b.render([0, 0, 64, 64], 64, 64, 8).map(|(_, _, px)| px.to_vec()).expect("renders");
        let r = parse(&b.run("paint.stroke", r##"{"points":[[8,32],[56,32]],"size":10,"hardness":1,"color":"#ff0000"}"##));
        assert_eq!(r["ok"], true, "{r}");
        let after = b.render([0, 0, 64, 64], 64, 64, 8).map(|(_, _, px)| px.to_vec()).expect("renders");
        assert_ne!(before, after, "the stroke is visible");
        assert_eq!(parse(&b.run("edit.undo", "{}"))["ok"], true);
        let undone = b.render([0, 0, 64, 64], 64, 64, 8).map(|(_, _, px)| px.to_vec()).expect("renders");
        assert_eq!(before, undone, "undo restores the canvas");
    }

    #[test]
    fn files_round_trip_through_the_engine_io() {
        let mut b = Bridge::new();
        assert_eq!(parse(&b.run("file.new", r#"{"width":40,"height":30,"background":"white"}"#))["ok"], true);
        assert_eq!(parse(&b.run("layer.new.layer", r#"{"name":"Ink"}"#))["ok"], true);
        let r = parse(&b.run("paint.stroke", r##"{"points":[[4,15],[36,15]],"size":6,"hardness":1,"color":"#0000ff"}"##));
        assert_eq!(r["ok"], true, "{r}");
        let dir = std::env::temp_dir().join(format!("graphix-bridge-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).expect("temp dir");
        for ext in ["psd", "png", "jpg", photocraft_format::EXTENSION] {
            let path = dir.join(format!("t.{ext}"));
            let path = path.to_str().expect("utf-8 temp path");
            // Opening a file makes it the active document; always save the original (index 0).
            assert_eq!(parse(&b.set_active(0))["ok"], true);
            let saved = parse(&b.run("file.saveACopy", &json!({"path": path}).to_string()));
            assert_eq!(saved["ok"], true, "save {ext}: {saved}");
            let opened = parse(&b.open_file(path, &format!("t.{ext}"), 0, false));
            assert_eq!(opened["ok"], true, "open {ext}: {opened}");
            assert_eq!(opened["result"]["width"], 40);
            assert_eq!(opened["result"]["height"], 30);
            if ext == "psd" || ext == photocraft_format::EXTENSION {
                assert!(opened["result"]["layers"].as_u64().unwrap_or(0) >= 2, "{ext} keeps the layers: {opened}");
            }
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn swatches_render_without_disturbing_the_document() {
        let mut b = Bridge::new();
        assert_eq!(parse(&b.run("file.new", r#"{"width":20,"height":20,"background":"white"}"#))["ok"], true);
        let rev = b.revision();
        let docs = b.session.documents().len();
        let g = b
            .swatch("layer.newFillLayer.gradient", r##"{"from":"#ff0000","to":"#0000ff","angle":0,"style":"linear"}"##, 32, 8, 4)
            .map(|(w, h, px)| (w, h, px.to_vec()))
            .expect("gradient swatch");
        assert_eq!((g.0, g.1), (32, 8));
        assert_ne!(g.2[0..4], g.2[(31 * 4)..(32 * 4)], "a gradient is not flat");
        let p = b.swatch("layer.newFillLayer.pattern", "{}", 16, 16, 4).map(|(w, h, _)| (w, h)).expect("pattern swatch");
        assert_eq!(p, (16, 16));
        assert_eq!(b.session.documents().len(), docs, "the swatch document is closed");
        assert_eq!(b.revision(), rev, "the user's document is untouched and still active");
        assert!(b.swatch("edit.fill", "{}", 8, 8, 4).is_err());
    }

    #[test]
    fn bad_input_is_an_error_envelope_not_a_panic() {
        let mut b = Bridge::new();
        assert_eq!(parse(&b.run("no.such.command", "{}"))["ok"], false);
        assert_eq!(parse(&b.run("file.new", "{not json"))["ok"], false);
        assert_eq!(parse(&b.inspect())["ok"], false);
        assert!(b.render([0, 0, 10, 10], 10, 10, 8).is_err());
        assert_eq!(parse(&b.open_file("/nonexistent/x.png", "x.png", 0, false))["ok"], false);
    }
}
